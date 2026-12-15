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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ca.uhn.fhir.context.BaseRuntimeChildDefinition;
import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.server.RestfulServer;
import ca.uhn.fhir.rest.server.RestfulServerUtils;
import ca.uhn.fhir.rest.server.method.ElementsParameter;
import ca.uhn.fhir.rest.server.servlet.ServletRequestDetails;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.Resource;
import org.junit.After;
import org.junit.Test;
import org.openmrs.module.fhir2.api.util.ElementSelection;
import org.openmrs.module.fhir2.api.util.FhirRequestContext;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Checks that a translator's use of {@link FhirRequestContext#isElementRequested(String, String)}
 * never changes what a client receives: for each {@code _summary} and {@code _elements} request
 * tested, encoding the resource translated with the request's {@link ElementSelection} must give
 * exactly what encoding the fully translated resource gives, with HAPI's response parser configured
 * as it would be for that request.
 * <p>
 * Subclasses supply a translator wired to {@link #fhirRequestContext} and an OpenMRS object rich
 * enough that every element listed by {@link #getSkippableElements()} is populated, which this base
 * class verifies so the comparisons are not vacuous. Where the real sub-translators give an element
 * an id, the fixtures should too, because HAPI always encodes element ids and so writes shells of
 * elements it otherwise filters out.
 */
public abstract class BaseElementSelectionTranslatorTest {
	
	private static final FhirContext FHIR_CONTEXT = FhirContext.forR4Cached();
	
	private static final RestfulServer SERVER = new RestfulServer(FHIR_CONTEXT);
	
	protected final FhirRequestContext fhirRequestContext = new FhirRequestContext();
	
	/** The FHIR resource type the translator produces, e.g. {@code "Patient"} */
	protected abstract String getResourceType();
	
	/** Translates the fixture object with the translator under test. */
	protected abstract Resource translate();
	
	/** The elements the translator under test skips when they are not requested. */
	protected abstract Collection<String> getSkippableElements();
	
	@After
	public void clearRequestContext() {
		fhirRequestContext.clear();
	}
	
	@Test
	public void shouldPopulateEverySkippableElementWhenNoSelectionApplies() {
		Resource resource = translate();
		
		for (String element : getSkippableElements()) {
			assertThat(element, valuesOf(resource, element), not(empty()));
		}
	}
	
	@Test
	public void shouldSkipEverySkippableElementThatIsNotRequested() {
		fhirRequestContext
		        .setElementSelection(ElementSelection.elements(getResourceType(), Collections.singletonList("id")));
		
		Resource resource = translate();
		
		for (String element : getSkippableElements()) {
			assertThat(element, valuesOf(resource, element), empty());
		}
	}
	
	@Test
	public void shouldEncodeTheSameWithSummary() {
		for (String summary : new String[] { "true", "false", "text", "data", "count" }) {
			assertEncodesTheSame("_summary", summary);
		}
	}
	
	@Test
	public void shouldEncodeTheSameWithEachSingleElement() {
		for (String element : topLevelElements()) {
			assertEncodesTheSame("_elements", element);
		}
	}
	
	@Test
	public void shouldEncodeTheSameWithEachPairOfElements() {
		List<String> elements = topLevelElements();
		for (int i = 0; i < elements.size(); i++) {
			for (int j = i + 1; j < elements.size(); j++) {
				assertEncodesTheSame("_elements", elements.get(i) + "," + elements.get(j));
			}
		}
	}
	
	@Test
	public void shouldEncodeTheSameWithNestedElements() {
		for (String element : getSkippableElements()) {
			assertEncodesTheSame("_elements", element + ".id");
		}
	}
	
	@Test
	public void shouldEncodeTheSameWithWildcardsAndMandatoryElements() {
		String type = getResourceType();
		for (String value : new String[] { "*", "*.id", "*.extension", type + ".*", type + ".*.id", "(mandatory)",
		        type + ".(mandatory)", type }) {
			assertEncodesTheSame("_elements", value);
		}
		
		for (String element : getSkippableElements()) {
			assertEncodesTheSame("_elements", "*." + element);
		}
	}
	
	private void assertEncodesTheSame(String parameter, String value) {
		Map<String, String[]> parameters = new HashMap<>();
		parameters.put(parameter, new String[] { value });
		
		ServletRequestDetails requestDetails = new ServletRequestDetails();
		requestDetails.setServer(SERVER);
		requestDetails.setServletRequest(new MockHttpServletRequest());
		requestDetails.setRestOperationType(RestOperationTypeEnum.READ);
		requestDetails.setResourceName(getResourceType());
		requestDetails.setParameters(parameters);
		
		fhirRequestContext.clear();
		String expected = encode(translate(), requestDetails);
		
		fhirRequestContext.setElementSelection(ElementSelection.fromRequest(FHIR_CONTEXT, getResourceType(),
		    RestfulServerUtils.determineSummaryMode(requestDetails),
		    ElementsParameter.getElementsValueOrNull(requestDetails, false)));
		String actual = encode(translate(), requestDetails);
		fhirRequestContext.clear();
		
		assertThat(parameter + "=" + value, actual, equalTo(expected));
	}
	
	private static String encode(Resource resource, ServletRequestDetails requestDetails) {
		IParser parser = FHIR_CONTEXT.newJsonParser();
		RestfulServerUtils.configureResponseParser(requestDetails, parser);
		return parser.encodeResourceToString(resource);
	}
	
	private List<String> topLevelElements() {
		List<String> elements = new ArrayList<>();
		for (BaseRuntimeChildDefinition child : FHIR_CONTEXT.getResourceDefinition(getResourceType())
		        .getChildrenAndExtension()) {
			elements.add(child.getElementName());
		}
		return elements;
	}
	
	private static List<Base> valuesOf(Resource resource, String element) {
		return resource.getNamedProperty(element).getValues();
	}
}
