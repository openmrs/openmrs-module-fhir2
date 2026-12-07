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

import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Element;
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
		
		// A rule is asked about an Authentication, which LegacyContextAuthentication takes from the
		// security context when one is published and builds from the UserContext otherwise, so either
		// alone is enough to judge by and only the absence of both leaves nothing to ask with.
		if (!Context.isSessionOpen() && SecurityContextHolder.getContext().getAuthentication() == null) {
			return false;
		}
		
		OpenmrsObject openmrsObject = (OpenmrsObject) object;
		return Authorize.isMasked(Authorize.maskIfDenied(openmrsObject));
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
}
