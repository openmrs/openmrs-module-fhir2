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

import java.beans.PropertyDescriptor;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.beanutils.PropertyUtils;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Element;
import org.hl7.fhir.r4.model.PrimitiveType;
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
		 * Only a display was withheld, on an element that still holds its value. Harmless to write back:
		 * the reference still carries its uuid, so the inbound translator resolves it to the same record it
		 * always did.
		 */
		DISPLAY_ONLY,
		/**
		 * A whole element was withheld - a reference, or a codeable concept - so it holds no uuid. Writing
		 * that back resolves to null and clears the association it stood for.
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
		
		MaskKind worst = MaskKind.NONE;
		
		if (isMaskedBase(base)) {
			// a primitive carrying the marker is a withheld display - the mask sits on the value's own
			// element, which is what _display is, and whatever holds it still holds its own value
			if (base instanceof PrimitiveType) {
				worst = MaskKind.DISPLAY_ONLY;
			} else {
				return MaskKind.WITHHELD_ELEMENT;
			}
		}
		
		for (Property child : base.children()) {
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
	 * Which of a record's own associations point at something this user may not read.
	 * <p>
	 * Named by property rather than by FHIR path on purpose. What a write would clear is an OpenMRS
	 * association, and a path through the resource only maps back to one inside the translator that
	 * built it - so a policy that has to name what it allows can only usefully name
	 * {@code Encounter.location}, not {@code Encounter.location.location}.
	 * <p>
	 * Reads every readable property, which initializes lazy associations, so this is for the path where
	 * something is already known to have been withheld - not for every write.
	 */
	public static final class RefusedFields {
		
		private final Map<String, Object> fields = new LinkedHashMap<>();
		
		private final Set<String> unaddressable = new LinkedHashSet<>();
		
		/** Property name to the value found there, which is the real record and not a mask. */
		public Map<String, Object> getFields() {
			return Collections.unmodifiableMap(fields);
		}
		
		/**
		 * Properties holding a collection with something refused inside it, or that could not be read.
		 * Never preserved: restoring a collection wholesale would discard a change the caller did make to
		 * it, and restoring one element of it generically is not something this can get right.
		 */
		public Set<String> getUnaddressable() {
			return Collections.unmodifiableSet(unaddressable);
		}
		
		public boolean isEmpty() {
			return fields.isEmpty() && unaddressable.isEmpty();
		}
	}
	
	/**
	 * @param record the stored record a write is about to be applied to
	 * @return the associations on it that a rule refuses to the current user
	 */
	public static RefusedFields refusedFields(OpenmrsObject record) {
		RefusedFields refused = new RefusedFields();
		if (record == null || !rulesCanApply()) {
			return refused;
		}
		
		for (PropertyDescriptor descriptor : PropertyUtils.getPropertyDescriptors(record)) {
			String name = descriptor.getName();
			if (descriptor.getReadMethod() == null || "class".equals(name)) {
				continue;
			}
			
			try {
				Object value = PropertyUtils.getProperty(record, name);
				if (value instanceof OpenmrsObject) {
					if (isRefused(value)) {
						refused.fields.put(name, value);
					}
				} else if (value instanceof Collection && containsRefused((Collection<?>) value)) {
					refused.unaddressable.add(name);
				}
			} catch (Exception e) {
				// Skipped, not recorded as refused. A getter can throw for reasons that have nothing to do
				// with the rules - DrugOrder.getDosingInstructionsInstance() throws when no dosing type is
				// set - and treating those as withheld refuses writes to records with nothing withheld at
				// all. Nothing is given up: the representation this is called for translated successfully,
				// so the translator read what it needed, and a write can only clear what the translator set.
				log.debug("Skipped {} on {} while looking for withheld associations", name,
				    record.getClass().getSimpleName(), e);
			}
		}
		
		return refused;
	}
	
	/**
	 * Whether any element is itself refused.
	 * <p>
	 * Only the elements, not what they point at. A refusal one hop further - a hidden provider behind
	 * an {@code EncounterProvider} - is caught by the caller instead: a whole element comes back
	 * withheld in the representation while this scan can attribute nothing, and an unattributable
	 * withholding refuses the write.
	 */
	private static boolean containsRefused(Collection<?> collection) {
		for (Object element : collection) {
			if (isRefused(element)) {
				return true;
			}
		}
		
		return false;
	}
	
	private static boolean isMaskedBase(Base base) {
		if (base instanceof Element) {
			return ((Element) base).hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
		}
		
		return base instanceof DomainResource
		        && ((DomainResource) base).hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI);
	}
}
