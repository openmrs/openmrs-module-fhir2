/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.masking;

import java.io.Serializable;

import org.openmrs.OpenmrsObject;
import org.openmrs.security.DomainObjectAuthorizationRule;
import org.springframework.security.core.Authentication;

/**
 * Refuses one record of one type, so a test can see what fhir2 does with an object a rule hides,
 * and can disarm the rule to prove the same read succeeds without it.
 * <p>
 * Deliberately not a bean, and registered by the test that needs it for its own duration only.
 * Contributing it to the context would change which path a read takes in every other test in this
 * module even while it refuses nothing, because {@code OpenmrsPermissionEvaluator} would report
 * that rules exist. Registered per test, everything else runs the no-rule path a server with no
 * rule module takes.
 */
public class MaskingTestRule implements DomainObjectAuthorizationRule {
	
	private final Class<?> targetType;
	
	/** The uuid this rule refuses, or null to refuse nothing. */
	public String deniedUuid;
	
	public MaskingTestRule(Class<?> targetType, String deniedUuid) {
		this.targetType = targetType;
		this.deniedUuid = deniedUuid;
	}
	
	@Override
	public Class<?> getTargetType() {
		return targetType;
	}
	
	@Override
	public boolean isAuthorized(Authentication authentication, Object targetDomainObject, Object permission) {
		String denied = deniedUuid;
		if (denied == null || !(targetDomainObject instanceof OpenmrsObject)) {
			return true;
		}
		
		return !denied.equals(((OpenmrsObject) targetDomainObject).getUuid());
	}
	
	@Override
	public boolean isAuthorized(Authentication authentication, Serializable targetId, Class<?> targetType,
	        Object permission) {
		// the id-keyed question, which Authorize never asks: it always has the object in hand
		return true;
	}
}
