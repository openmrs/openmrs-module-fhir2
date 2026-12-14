/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.translators.impl;

import static lombok.AccessLevel.PROTECTED;

import lombok.Getter;
import lombok.Setter;
import org.hl7.fhir.r4.model.Coding;
import org.openmrs.Location;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.dao.impl.FhirEncounterClassMapDaoImpl;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class BaseEncounterTranslator {
	
	@Getter(PROTECTED)
	@Setter(value = PROTECTED, onMethod_ = @Autowired)
	private FhirEncounterClassMapDaoImpl encounterClassMap;
	
	protected Coding mapLocationToClass(Location location) {
		Coding coding = new Coding();
		coding.setSystem(FhirConstants.ENCOUNTER_CLASS_VALUE_SET_URI);
		// The default code for anything that cannot be matched with FHIR codes.
		coding.setCode("AMB");
		if (location == null || FhirMaskingUtils.isRefused(location)) {
			// the class is looked up by the location's uuid, so a refused location keeps the default rather
			// than the class mapped for it - the location reference beside it is already a mask
			return coding;
		}
		
		String classCode = encounterClassMap.getFhirClass(location.getUuid());
		if (classCode != null) {
			coding.setCode(classCode);
		}
		return coding;
	}
	
}
