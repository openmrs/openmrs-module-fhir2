/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.util;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Element;
import org.hl7.fhir.r4.model.Property;
import org.hl7.fhir.r4.model.Reference;
import org.openmrs.OpenmrsObject;
import org.openmrs.api.context.Context;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.security.Authorize;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Whether a {@link org.openmrs.security.DomainObjectAuthorizationRule} refuses a record to the
 * current user, and what stands in for one that it does.
 * <p>
 * A refused record is withheld rather than dropped: the element it would have filled carries the
 * {@code data-absent-reason} extension with code {@code masked}, so a client can tell data it may
 * not see from data that does not exist. The reference itself is not kept, because
 * {@link Authorize#MASKED_UUID_PREFIX} means a mask reports a substitute uuid that resolves to no
 * record - a reference built from one would be a dangling pointer.
 * <p>
 * The rule a translator has to follow: <strong>a value read off a record other than the one being
 * rendered is withheld when a rule refuses that record</strong>, whether it arrives as a reference,
 * a code or a plain value. Three shapes cover every case, and which one applies is decided by what
 * there is to carry the reason, not by the type of the value:
 * <ul>
 * <li>a whole element - {@link #maskedReference()}, {@link #maskedCodeableConcept()},
 * {@link #maskedCoding()};</li>
 * <li>a single value whose holder stays - {@link #maskValue(Element)}, and
 * {@link #maskDisplay(Reference)} for the one case a write cannot lose;</li>
 * <li>a repeating element, which has nothing to hang a reason on, so the entry is left out.</li>
 * </ul>
 * A check belongs in whichever translator reads the related record, so that every caller inherits
 * it from one place: {@code ConceptTranslatorImpl} for a concept,
 * {@code ReferenceHandlingTranslator} for a reference, {@code EncounterTypeTranslatorImpl} for an
 * encounter type. Only a value read inline, with no translator of its own to put it in, is checked
 * at the join itself.
 */
@Slf4j
public final class FhirMaskingUtils {
	
	private FhirMaskingUtils() {
	}
	
	/**
	 * Whether a registered rule refuses {@code object} to the current user. Safe to call from a unit
	 * test with no session and no authentication, where it answers false: nothing can have been loaded
	 * from the database without an identity, so the only objects reaching it there are ones the test
	 * built itself.
	 *
	 * @param object the object about to be translated, may be null or already a mask
	 * @return true if {@code object} must not be shown to the current user
	 */
	public static boolean isRefused(Object object) {
		if (!(object instanceof OpenmrsObject)) {
			return false;
		}
		
		if (Authorize.isMasked(object)) {
			return true;
		}
		
		if (!rulesCanApply()) {
			return false;
		}
		
		OpenmrsObject openmrsObject = (OpenmrsObject) object;
		return Authorize.isMasked(Authorize.maskIfDenied(openmrsObject));
	}
	
	/**
	 * Whether there is anyone to judge by, and therefore anything a rule could refuse.
	 * <p>
	 * A rule is asked about an {@code Authentication}, which {@code LegacyContextAuthentication} takes
	 * from the security context when one is published and builds from the {@code UserContext}
	 * otherwise, so either alone is enough and only the absence of both leaves nothing to ask with.
	 * <p>
	 * False is the answer in a unit test of this module, or of a module depending on it, which is why
	 * every entry point here has to consult this before reaching for the service context: nothing can
	 * have been loaded from the database without an identity, so the only records in play are ones the
	 * test built itself, and {@code Context.getRegisteredComponents} would throw rather than answer.
	 */
	public static boolean rulesCanApply() {
		return Context.isSessionOpen() || SecurityContextHolder.getContext().getAuthentication() != null;
	}
	
	/**
	 * Whether anything could refuse a record here: someone to judge by, and at least one rule
	 * registered to judge with.
	 * <p>
	 * For the work a caller does <em>around</em> a masking call rather than in it - translating a
	 * record a second time to find out whether any of it came back withheld, or reading one before
	 * deleting it so that there is still something to refuse. On an installation with no rules, which
	 * is every installation that has not deployed a module providing them, that work buys nothing.
	 * <p>
	 * Deliberately not asked before {@link #isRefused(Object)}: {@link Authorize#maskIfDenied} already
	 * returns early when nothing is registered, off the same evaluator lookup this would make, so
	 * asking first would add a lookup rather than save one.
	 *
	 * @return true if a {@link org.openmrs.security.DomainObjectAuthorizationRule} could refuse
	 *         something to the current user
	 */
	public static boolean hasRules() {
		if (!rulesCanApply()) {
			return false;
		}
		
		try {
			return Authorize.hasRules();
		} catch (RuntimeException e) {
			// A context that has an identity but no OpenmrsPermissionEvaluator registered, which is what a web
			// test of this module or of one depending on it has: Authorize reaches for the evaluator and finds
			// nothing. No rule can refuse anything there either - every masking call goes through the same
			// lookup - so the answer is that there are none, rather than a failed response.
			log.debug("Could not determine whether any authorization rule is registered; assuming none", e);
			return false;
		}
	}
	
	/**
	 * A reference holding nothing but the reason it holds nothing. Deliberately carries no
	 * {@code reference}, {@code type}, {@code identifier} or {@code display}: the type alone is a
	 * disclosure, and a mask's uuid points at no record.
	 */
	public static Reference maskedReference() {
		Reference reference = new Reference();
		reference.addExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI,
		    new CodeType(FhirConstants.DATA_ABSENT_REASON_MASKED));
		return reference;
	}
	
	/**
	 * A codeable concept holding nothing but the reason it holds nothing. No {@code coding} and no
	 * {@code text}: a concept's uuid is the code of its first coding, and a mask's uuid is a
	 * substitute.
	 */
	public static CodeableConcept maskedCodeableConcept() {
		CodeableConcept codeableConcept = new CodeableConcept();
		codeableConcept.addExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI,
		    new CodeType(FhirConstants.DATA_ABSENT_REASON_MASKED));
		return codeableConcept;
	}
	
	/**
	 * A coding holding nothing but the reason it holds nothing, for the translators that build a
	 * {@code Coding} straight from a concept rather than through {@code ConceptTranslator}: the code is
	 * either the concept's uuid or one of its external mappings, and the display is its name.
	 */
	public static Coding maskedCoding() {
		Coding coding = new Coding();
		coding.addExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI,
		    new CodeType(FhirConstants.DATA_ABSENT_REASON_MASKED));
		return coding;
	}
	
	/**
	 * Withholds only a reference's {@code display}, leaving the reference itself usable.
	 * <p>
	 * For the case the whole-element masks above do not cover: a display read off a record other than
	 * the one being referred to. A practitioner reference is to a {@code Provider} but shows its
	 * {@code Person}'s name, so a rule refusing the person has to take the name without taking the
	 * reference - the provider was never refused, and dropping it would hide a record nobody objected
	 * to. The extension goes on the display's own element, which is what {@code _display} is in the
	 * serialized form.
	 *
	 * @param reference the reference whose display must be withheld
	 * @return {@code reference}, for chaining
	 */
	public static Reference maskDisplay(Reference reference) {
		reference.getDisplayElement().addExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI,
		    new CodeType(FhirConstants.DATA_ABSENT_REASON_MASKED));
		return reference;
	}
	
	/**
	 * Withholds a single value, leaving whatever holds it otherwise intact.
	 * <p>
	 * For a value read off a record other than the one being rendered: a practitioner's birth date and
	 * gender come from its {@code Person}, so a rule refusing the person has to take those without
	 * taking the practitioner, which nobody objected to. The same shape as
	 * {@link #maskDisplay(Reference)}, and the same serialized form - the extension goes on the value's
	 * own element, which is what a leading underscore is in JSON.
	 * <p>
	 * A repeating element has no equivalent: there is no single element to carry the reason, so a name
	 * or an address read off a refused record is left out instead.
	 *
	 * @param element the element whose value must be withheld
	 */
	public static void maskValue(Element element) {
		if (element != null) {
			element.addExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI,
			    new CodeType(FhirConstants.DATA_ABSENT_REASON_MASKED));
		}
	}
	
	/**
	 * @param element the element to test, may be null
	 * @return true if {@code element} stands in for a record a rule refused
	 */
	public static boolean isMasked(Element element) {
		return element != null && element.hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
	}
	
	/**
	 * What kind of withholding a representation carries, which is what decides whether writing it back
	 * could lose anything.
	 */
	public enum MaskKind {
		/** Nothing was withheld. */
		NONE,
		/**
		 * Only a reference's display was withheld. Harmless to write back: the reference beside it still
		 * carries its uuid, so the inbound translator resolves it to the same record it always did.
		 */
		DISPLAY_ONLY,
		/**
		 * Something was withheld that nothing else carries - a reference, a codeable concept, or a value
		 * like a lot number. Writing it back resolves to null and clears what it stood for.
		 */
		WITHHELD_ELEMENT
	}
	
	/**
	 * Whether anything anywhere in {@code base} was withheld, at any depth.
	 *
	 * @param base a resource or element, may be null
	 * @return true if any element under {@code base} carries the masked marker
	 */
	public static boolean containsMask(Base base) {
		return maskKind(base) != MaskKind.NONE;
	}
	
	/**
	 * The most consequential withholding anywhere in {@code base}.
	 * <p>
	 * Asked of the representation the server itself builds from the stored record, never of a payload a
	 * client sent: a client that strips the extension would otherwise be told there is nothing hidden.
	 *
	 * @param base a resource or element, may be null
	 * @return {@link MaskKind#WITHHELD_ELEMENT} if any whole element was withheld, otherwise
	 *         {@link MaskKind#DISPLAY_ONLY} if only a display was, otherwise {@link MaskKind#NONE}
	 */
	public static MaskKind maskKind(Base base) {
		return maskKind(base, Collections.newSetFromMap(new IdentityHashMap<>()));
	}
	
	/**
	 * @param visited elements already walked, by identity: {@code Reference.getResource()} can point
	 *            back at an ancestor, and a FHIR tree with a resolved reference in it is not a tree
	 */
	private static MaskKind maskKind(Base base, Set<Base> visited) {
		if (base == null || !visited.add(base)) {
			return MaskKind.NONE;
		}
		
		if (isMaskedBase(base)) {
			return MaskKind.WITHHELD_ELEMENT;
		}
		
		MaskKind worst = MaskKind.NONE;
		
		// A reference's display is the one withheld value a write cannot lose, because the reference
		// beside it still carries the uuid and the inbound translator reads that. Judged here, where it is
		// known to be a display, rather than by its type: a withheld value that is the only carrier of its
		// own field - a practitioner's gender, an immunization's lot number - is a primitive too, and
		// writing one of those back does clear it.
		boolean reference = base instanceof Reference;
		if (reference && isMaskedBase(((Reference) base).getDisplayElement())) {
			worst = MaskKind.DISPLAY_ONLY;
		}
		
		for (Property child : base.children()) {
			if (reference && "display".equals(child.getName())) {
				continue;
			}
			
			for (Base value : child.getValues()) {
				MaskKind found = maskKind(value, visited);
				if (found == MaskKind.WITHHELD_ELEMENT) {
					return MaskKind.WITHHELD_ELEMENT;
				}
				if (found == MaskKind.DISPLAY_ONLY) {
					worst = MaskKind.DISPLAY_ONLY;
				}
			}
		}
		
		return worst;
	}
	
	private static boolean isMaskedBase(Base base) {
		if (base instanceof Element) {
			return ((Element) base).hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
		}
		
		return base instanceof DomainResource
		        && ((DomainResource) base).hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
	}
}
