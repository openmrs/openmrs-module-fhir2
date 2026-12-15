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
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import java.util.HashMap;
import java.util.Map;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.api.server.RequestDetails;
import ca.uhn.fhir.rest.server.RestfulServer;
import ca.uhn.fhir.rest.server.servlet.ServletRequestDetails;
import org.junit.Before;
import org.junit.Test;
import org.openmrs.module.fhir2.api.util.FhirRequestContext;

public class FhirRequestContextInterceptorTest {
	
	private static final String OPENMRS_ENCOUNTER_PROFILE = "http://fhir.openmrs.org/StructureDefinition/openmrs-encounter";
	
	private static final String OPENMRS_VISIT_PROFILE = "http://fhir.openmrs.org/StructureDefinition/openmrs-visit";
	
	private static final String ENCOUNTER = "Encounter";
	
	private static final RestfulServer R4_SERVER = new RestfulServer(FhirContext.forR4Cached());
	
	private static final RestfulServer R3_SERVER = new RestfulServer(FhirContext.forDstu3Cached());
	
	private FhirRequestContext context;
	
	private FhirRequestContextInterceptor interceptor;
	
	@Before
	public void setUp() {
		context = new FhirRequestContext();
		interceptor = new FhirRequestContextInterceptor();
		interceptor.setFhirRequestContext(context);
	}
	
	@Test
	public void shouldCaptureNothingWhenNoProfileRequested() {
		interceptor.captureRequestContext(requestWithParameters(new HashMap<>()));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), empty());
	}
	
	@Test
	public void shouldCaptureASingleRequestedProfile() {
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_VISIT_PROFILE));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), contains(OPENMRS_VISIT_PROFILE));
	}
	
	@Test
	public void shouldFlattenACommaSeparatedProfileList() {
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_ENCOUNTER_PROFILE + "," + OPENMRS_VISIT_PROFILE));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), contains(OPENMRS_ENCOUNTER_PROFILE, OPENMRS_VISIT_PROFILE));
	}
	
	@Test
	public void shouldFlattenRepeatedProfileParameters() {
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_ENCOUNTER_PROFILE, OPENMRS_VISIT_PROFILE));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), contains(OPENMRS_ENCOUNTER_PROFILE, OPENMRS_VISIT_PROFILE));
	}
	
	@Test
	public void shouldIgnoreBlankProfileValues() {
		interceptor.captureRequestContext(requestWithProfile("  ", "", OPENMRS_VISIT_PROFILE + " "));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), contains(OPENMRS_VISIT_PROFILE));
	}
	
	@Test
	public void shouldReplaceProfilesCapturedForAnEarlierRequest() {
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_ENCOUNTER_PROFILE));
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_VISIT_PROFILE));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), contains(OPENMRS_VISIT_PROFILE));
	}
	
	/**
	 * A request without {@code _profile} must not inherit whatever the previous request on this thread
	 * asked for.
	 */
	@Test
	public void shouldClearProfilesWhenAProfilelessRequestFollowsAProfiledOne() {
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_VISIT_PROFILE));
		interceptor.captureRequestContext(requestWithParameters(new HashMap<>()));
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), empty());
	}
	
	@Test
	public void shouldClearCapturedProfilesOnceProcessingCompletes() {
		RequestDetails requestDetails = requestWithProfile(OPENMRS_VISIT_PROFILE);
		interceptor.captureRequestContext(requestDetails);
		
		interceptor.clearRequestContext(requestDetails);
		
		assertThat(context.getRequestedProfiles(ENCOUNTER), empty());
	}
	
	@Test
	public void shouldOnlyExposeProfilesToTheSearchedResourceType() {
		interceptor.captureRequestContext(requestWithProfile(OPENMRS_VISIT_PROFILE));
		
		assertThat(context.getRequestedProfiles("Location"), empty());
	}
	
	@Test
	public void shouldRequestEveryElementWithoutSummaryOrElements() {
		interceptor.captureRequestContext(requestWithParameters(new HashMap<>()));
		
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(true));
	}
	
	@Test
	public void shouldCaptureElementsForASearch() {
		interceptor.captureRequestContext(requestWithElements(RestOperationTypeEnum.SEARCH_TYPE, "subject"));
		
		assertThat(context.isElementRequested(ENCOUNTER, "subject"), is(true));
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(false));
	}
	
	@Test
	public void shouldCaptureElementsForARead() {
		interceptor.captureRequestContext(requestWithElements(RestOperationTypeEnum.READ, "subject"));
		
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(false));
	}
	
	@Test
	public void shouldCaptureSummaryForASearch() {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put("_summary", new String[] { "true" });
		interceptor.captureRequestContext(request(R4_SERVER, RestOperationTypeEnum.SEARCH_TYPE, parameters));
		
		assertThat(context.isElementRequested(ENCOUNTER, "subject"), is(true));
		assertThat(context.isElementRequested(ENCOUNTER, "extension"), is(false));
	}
	
	/**
	 * An update or patch translates the stored resource before applying the change, so these must see
	 * every element whatever the request asks to have returned.
	 */
	@Test
	public void shouldNotCaptureElementsForOperationsOtherThanReadAndSearch() {
		for (RestOperationTypeEnum operation : new RestOperationTypeEnum[] { RestOperationTypeEnum.UPDATE,
		        RestOperationTypeEnum.PATCH, RestOperationTypeEnum.CREATE,
		        RestOperationTypeEnum.EXTENDED_OPERATION_INSTANCE }) {
			interceptor.captureRequestContext(requestWithElements(operation, "subject"));
			
			assertThat(operation.name(), context.isElementRequested(ENCOUNTER, "participant"), is(true));
		}
	}
	
	/**
	 * The elements an include reads are added by the bundle provider resolving it, which keeps the
	 * includes for every page.
	 */
	@Test
	public void shouldCaptureElementsWhenResourcesAreIncluded() {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put("_elements", new String[] { "status" });
		parameters.put("_include", new String[] { "Encounter:subject" });
		
		interceptor.captureRequestContext(request(R4_SERVER, RestOperationTypeEnum.SEARCH_TYPE, parameters));
		
		assertThat(context.isElementRequested(ENCOUNTER, "subject"), is(false));
	}
	
	/**
	 * HAPI applies unqualified {@code _elements} on a page, which has no resource type, to every type.
	 */
	@Test
	public void shouldCaptureElementsForASearchPageForEveryResourceType() {
		RequestDetails requestDetails = requestWithElements(RestOperationTypeEnum.GET_PAGE, "subject");
		requestDetails.setResourceName(null);
		
		interceptor.captureRequestContext(requestDetails);
		
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(false));
		assertThat(context.isElementRequested("Observation", "code"), is(false));
		assertThat(context.isElementRequested("Observation", "subject"), is(true));
	}
	
	/**
	 * HAPI's paging links do not carry {@code _summary}, so a later page of a summary search is encoded
	 * whole and must be translated whole.
	 */
	@Test
	public void shouldRequestEveryElementForASearchPageWithoutSummary() {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put("_summary", new String[] { "true" });
		interceptor.captureRequestContext(request(R4_SERVER, RestOperationTypeEnum.SEARCH_TYPE, parameters));
		
		interceptor.captureRequestContext(request(R4_SERVER, RestOperationTypeEnum.GET_PAGE, new HashMap<>()));
		
		assertThat(context.isElementRequested(ENCOUNTER, "extension"), is(true));
	}
	
	@Test
	public void shouldNotCaptureElementsOnAnR3Server() {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put("_elements", new String[] { "subject" });
		interceptor.captureRequestContext(request(R3_SERVER, RestOperationTypeEnum.SEARCH_TYPE, parameters));
		
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(true));
	}
	
	@Test
	public void shouldClearElementsWhenARequestWithoutThemFollows() {
		interceptor.captureRequestContext(requestWithElements(RestOperationTypeEnum.SEARCH_TYPE, "subject"));
		interceptor.captureRequestContext(requestWithParameters(new HashMap<>()));
		
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(true));
	}
	
	@Test
	public void shouldClearCapturedElementsOnceProcessingCompletes() {
		RequestDetails requestDetails = requestWithElements(RestOperationTypeEnum.SEARCH_TYPE, "subject");
		interceptor.captureRequestContext(requestDetails);
		
		interceptor.clearRequestContext(requestDetails);
		
		assertThat(context.isElementRequested(ENCOUNTER, "participant"), is(true));
	}
	
	private static RequestDetails requestWithElements(RestOperationTypeEnum operation, String... values) {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put("_elements", values);
		return request(R4_SERVER, operation, parameters);
	}
	
	private static RequestDetails requestWithProfile(String... values) {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put("_profile", values);
		return requestWithParameters(parameters);
	}
	
	private static RequestDetails requestWithParameters(Map<String, String[]> parameters) {
		return request(R4_SERVER, RestOperationTypeEnum.SEARCH_TYPE, parameters);
	}
	
	private static RequestDetails request(RestfulServer server, RestOperationTypeEnum operation,
	        Map<String, String[]> parameters) {
		ServletRequestDetails requestDetails = new ServletRequestDetails();
		requestDetails.setServer(server);
		requestDetails.setRestOperationType(operation);
		requestDetails.setResourceName(ENCOUNTER);
		requestDetails.setParameters(parameters);
		return requestDetails;
	}
}
