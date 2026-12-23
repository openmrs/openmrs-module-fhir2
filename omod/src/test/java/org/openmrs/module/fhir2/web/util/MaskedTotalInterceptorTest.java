/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.web.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import ca.uhn.fhir.context.FhirContext;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.Test;

/**
 * What the interceptor does to a bundle. Whether it should act is
 * {@code FhirMaskingUtils.hasRules()}, which needs a service context to answer, so these drive that
 * answer directly and check the effect on the response.
 */
public class MaskedTotalInterceptorTest {
	
	private static final int TOTAL = 17;
	
	private MaskedTotalInterceptor interceptorThatStrips() {
		return new MaskedTotalInterceptor() {
			
			@Override
			protected boolean totalCouldBeWrong() {
				return true;
			}
		};
	}
	
	private MaskedTotalInterceptor interceptorThatLeavesItAlone() {
		return new MaskedTotalInterceptor() {
			
			@Override
			protected boolean totalCouldBeWrong() {
				return false;
			}
		};
	}
	
	private Bundle searchSet() {
		Bundle bundle = new Bundle();
		bundle.setType(Bundle.BundleType.SEARCHSET);
		bundle.setTotal(TOTAL);
		bundle.addEntry().setResource(new Patient());
		return bundle;
	}
	
	@Test
	public void handleOutgoingResponse_shouldRemoveTheTotalWhereARuleCouldHaveFilteredTheBundle() {
		Bundle bundle = searchSet();
		
		interceptorThatStrips().handleOutgoingResponse(bundle);
		
		assertThat(bundle.hasTotal(), is(false));
		// what a client actually receives: no total element at all, rather than one with no value
		assertThat(FhirContext.forR4Cached().newJsonParser().encodeResourceToString(bundle),
		    not(containsString("\"total\"")));
		// and the entries it was asked for are still there
		assertThat(bundle.getEntry().size(), equalTo(1));
	}
	
	@Test
	public void handleOutgoingResponse_shouldLeaveTheTotalAloneWhereNoRuleCouldHaveFilteredIt() {
		Bundle bundle = searchSet();
		
		interceptorThatLeavesItAlone().handleOutgoingResponse(bundle);
		
		assertThat(bundle.hasTotal(), is(true));
		assertThat(bundle.getTotal(), equalTo(TOTAL));
	}
	
	/**
	 * The R3 servlet serves dstu3 bundles, and the same interceptor is registered on both.
	 */
	@Test
	public void handleOutgoingResponse_shouldRemoveTheTotalFromAnR3Bundle() {
		org.hl7.fhir.dstu3.model.Bundle bundle = new org.hl7.fhir.dstu3.model.Bundle();
		bundle.setType(org.hl7.fhir.dstu3.model.Bundle.BundleType.SEARCHSET);
		bundle.setTotal(TOTAL);
		
		interceptorThatStrips().handleOutgoingResponse(bundle);
		
		assertThat(bundle.hasTotal(), is(false));
	}
	
	/**
	 * A read returns a resource rather than a bundle, and there is nothing to strip from it.
	 */
	@Test
	public void handleOutgoingResponse_shouldLeaveAResourceThatIsNotABundleAlone() {
		Patient patient = new Patient();
		patient.setId("61b38324-e2fd-4feb-95b7-9e9a2a4400df");
		
		interceptorThatStrips().handleOutgoingResponse(patient);
		
		assertThat(patient.getIdElement().getIdPart(), equalTo("61b38324-e2fd-4feb-95b7-9e9a2a4400df"));
	}
	
	@Test
	public void handleOutgoingResponse_shouldTolerateANullResponseResource() {
		assertThat(interceptorThatStrips().handleOutgoingResponse(null), is(true));
	}
}
