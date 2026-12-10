/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api;

import org.hl7.fhir.instance.model.api.IBaseResource;
import org.openmrs.security.DomainObjectAuthorizationRule;

/**
 * Lets one withheld field stop refusing the write it is part of.
 * <p>
 * FM2-703 refuses a write to a record this user was shown with anything withheld, because a
 * withheld element holds no uuid and writing it back resolves to null, clearing what it stood for.
 * That is the right default - it cannot silently destroy anything - but it makes a record read-only
 * to anyone who cannot see all of it, which is the wrong trade for a record people have to keep
 * editing. An observation group with one withheld member is the case that prompted this.
 * <p>
 * Per field rather than per record type, because a field is the granularity of what a write clears
 * and a type-wide exception would wave through every other association on the record as well.
 * <p>
 * Named by FHIR path - {@code Encounter.location.location}, {@code Observation.encounter} - which
 * is what the client sees and what the server can report without reading the record a second time.
 * <p>
 * Registration is the same as for a {@link DomainObjectAuthorizationRule}: a Spring bean in a
 * module, found through {@code Context.getRegisteredComponents}. Any policy permitting a path is
 * enough, so two policies cannot contradict each other into refusing what one of them allowed.
 * <h2>What permitting a path does and does not do</h2>
 * <p>
 * It does not hand the value over. Nothing is read from the withheld record and nothing is written:
 * the element simply is not applied, so the stored association stays exactly as it was. The
 * response is translated after the write like any other, which withholds it again.
 * <p>
 * It only works where the inbound translator knows to leave a withheld element alone, which is not
 * everywhere yet - see
 * {@link org.openmrs.module.fhir2.api.util.FhirMaskingUtils#PRESERVABLE_PATHS}. A path outside that
 * set still refuses the write however many policies permit it, because the alternative is to take a
 * policy's word for it and clear the field.
 */
public interface MaskedWritePolicy {
	
	/**
	 * @param resource the resource as this user was shown it, with the withheld elements marked
	 * @param path the FHIR path of one withheld element, as {@code Encounter.location.location}
	 * @return true to let the write proceed with that element left unapplied
	 */
	boolean permitsWithheld(IBaseResource resource, String path);
}
