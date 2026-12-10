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

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.CodeableConcept;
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
 */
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
	
	/**
	 * The FHIR paths whose inbound translator leaves a withheld element alone instead of applying it,
	 * and which a {@link org.openmrs.module.fhir2.api.MaskedWritePolicy} can therefore permit.
	 * <p>
	 * An explicit list rather than a convention, because getting it wrong loses data: a path permitted
	 * here whose translator still applies the element would clear exactly the association the refusal
	 * was protecting. Adding a path means adding the check at the site that writes it - one
	 * {@code isMasked} test - and a test that the stored value survives the round trip.
	 */
	public static final Set<String> PRESERVABLE_PATHS = Collections
	        .unmodifiableSet(new LinkedHashSet<>(Arrays.asList("Encounter.subject", "Encounter.location.location")));
	
	/**
	 * The paths of everything withheld in {@code resource}, so a caller can say which fields it is
	 * refusing over and a policy can be asked about them one at a time.
	 * <p>
	 * A reference's own display is left out: it is the one withholding a write cannot lose, since the
	 * reference beside it still carries the uuid. Everything {@link #maskKind} would call
	 * {@link MaskKind#WITHHELD_ELEMENT} is reported.
	 *
	 * @param resource a resource, may be null
	 * @return the withheld paths, in the order the walk found them
	 */
	public static Set<String> withheldPaths(Base resource) {
		Set<String> paths = new LinkedHashSet<>();
		if (resource != null) {
			withheldPaths(resource, resource.fhirType(), paths, Collections.newSetFromMap(new IdentityHashMap<>()));
		}
		return paths;
	}
	
	private static void withheldPaths(Base base, String path, Set<String> paths, Set<Base> visited) {
		if (base == null || !visited.add(base)) {
			return;
		}
		
		if (isMaskedBase(base)) {
			paths.add(path);
			return;
		}
		
		boolean reference = base instanceof Reference;
		for (Property child : base.children()) {
			// the display of a reference is the harmless case, and reporting it would invite a policy to
			// permit something that never needed permitting
			if (reference && "display".equals(child.getName())) {
				continue;
			}
			
			for (Base value : child.getValues()) {
				withheldPaths(value, path + "." + child.getName(), paths, visited);
			}
		}
	}
	
	private static boolean isMaskedBase(Base base) {
		if (base instanceof Element) {
			return ((Element) base).hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
		}
		
		return base instanceof DomainResource
		        && ((DomainResource) base).hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
	}
}
