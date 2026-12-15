/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.search;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.not;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import ca.uhn.fhir.model.api.Include;
import ca.uhn.fhir.rest.annotation.IncludeParam;
import ca.uhn.fhir.rest.annotation.Search;
import ca.uhn.fhir.rest.server.IResourceProvider;
import org.junit.Test;
import org.openmrs.module.fhir2.api.util.ElementSelection;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.util.ClassUtils;

/**
 * Checks that {@link ElementSelection#withElementsReadBy} requests, for every {@code _include} an
 * R4 resource provider accepts, the element {@link SearchQueryIncludeImpl} reads to resolve it. The
 * accepted includes are read from the providers' {@link IncludeParam} annotations; the element each
 * one reads is listed in {@link #ELEMENT_READ_BY_INCLUDE}, mirroring the handlers in
 * {@code SearchQueryIncludeImpl}, and must be added there when a provider accepts a new include. R3
 * is not covered because no element selection is applied to R3 requests.
 */
public class SearchQueryIncludeElementsTest {
	
	private static final String R4_PROVIDERS = "org.openmrs.module.fhir2.providers.r4";
	
	private static final Map<String, String> ELEMENT_READ_BY_INCLUDE = new HashMap<>();
	
	static {
		ELEMENT_READ_BY_INCLUDE.put("AllergyIntolerance:patient", "patient");
		ELEMENT_READ_BY_INCLUDE.put("Condition:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("DiagnosticReport:encounter", "encounter");
		ELEMENT_READ_BY_INCLUDE.put("DiagnosticReport:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("DiagnosticReport:result", "result");
		ELEMENT_READ_BY_INCLUDE.put("Encounter:location", "location");
		ELEMENT_READ_BY_INCLUDE.put("Encounter:part-of", "partOf");
		ELEMENT_READ_BY_INCLUDE.put("Encounter:participant", "participant");
		ELEMENT_READ_BY_INCLUDE.put("Encounter:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("Location:partof", "partOf");
		ELEMENT_READ_BY_INCLUDE.put("MedicationDispense:context", "context");
		ELEMENT_READ_BY_INCLUDE.put("MedicationDispense:medication", "medication");
		ELEMENT_READ_BY_INCLUDE.put("MedicationDispense:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("MedicationDispense:performer", "performer");
		ELEMENT_READ_BY_INCLUDE.put("MedicationDispense:prescription", "authorizingPrescription");
		ELEMENT_READ_BY_INCLUDE.put("MedicationRequest:encounter", "encounter");
		ELEMENT_READ_BY_INCLUDE.put("MedicationRequest:medication", "medication");
		ELEMENT_READ_BY_INCLUDE.put("MedicationRequest:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("MedicationRequest:requester", "requester");
		ELEMENT_READ_BY_INCLUDE.put("Observation:encounter", "encounter");
		ELEMENT_READ_BY_INCLUDE.put("Observation:has-member", "hasMember");
		ELEMENT_READ_BY_INCLUDE.put("Observation:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("Person:link", "link");
		ELEMENT_READ_BY_INCLUDE.put("Person:patient", "link");
		ELEMENT_READ_BY_INCLUDE.put("RelatedPerson:patient", "patient");
		ELEMENT_READ_BY_INCLUDE.put("ServiceRequest:encounter", "encounter");
		ELEMENT_READ_BY_INCLUDE.put("ServiceRequest:patient", "subject");
		ELEMENT_READ_BY_INCLUDE.put("ServiceRequest:requester", "requester");
		ELEMENT_READ_BY_INCLUDE.put("Task:based-on", "basedOn");
		ELEMENT_READ_BY_INCLUDE.put("Task:encounter", "encounter");
		ELEMENT_READ_BY_INCLUDE.put("Task:owner", "owner");
		ELEMENT_READ_BY_INCLUDE.put("Task:patient", "for");
	}
	
	@Test
	public void shouldFindTheIncludesTheProvidersAccept() {
		assertThat(acceptedIncludes(), not(empty()));
	}
	
	@Test
	public void shouldKnowTheElementEveryAcceptedIncludeReads() {
		List<String> unknown = new ArrayList<>();
		for (String value : acceptedIncludes()) {
			if (!ELEMENT_READ_BY_INCLUDE.containsKey(key(new Include(value)))) {
				unknown.add(value);
			}
		}
		
		assertThat(unknown, empty());
	}
	
	@Test
	public void shouldRequestTheElementEveryAcceptedIncludeReads() {
		List<String> notRequested = new ArrayList<>();
		
		for (String value : acceptedIncludes()) {
			Include include = new Include(value);
			String element = ELEMENT_READ_BY_INCLUDE.get(key(include));
			if (element == null) {
				continue;
			}
			
			String resourceType = include.getParamType();
			ElementSelection selection = ElementSelection.elements(resourceType, Collections.singletonList("id"))
			        .withElementsReadBy(Collections.singleton(include));
			
			if (!selection.isRequested(resourceType, element)) {
				notRequested.add(value + " reads " + element);
			}
		}
		
		assertThat(notRequested, empty());
	}
	
	/**
	 * {@code Type:param}, without any target type such as the {@code :Patient} of
	 * {@code Person:link:Patient}
	 */
	private static String key(Include include) {
		return include.getParamType() + ":" + include.getParamName();
	}
	
	/** The forward includes allowed by the {@link Search} methods of the R4 resource providers. */
	private static Set<String> acceptedIncludes() {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AssignableTypeFilter(IResourceProvider.class));
		
		Set<String> includes = new TreeSet<>();
		for (BeanDefinition provider : scanner.findCandidateComponents(R4_PROVIDERS)) {
			Class<?> providerClass = ClassUtils.resolveClassName(provider.getBeanClassName(), null);
			for (Method method : providerClass.getMethods()) {
				if (!method.isAnnotationPresent(Search.class)) {
					continue;
				}
				
				for (Annotation[] parameterAnnotations : method.getParameterAnnotations()) {
					for (Annotation annotation : parameterAnnotations) {
						if (annotation instanceof IncludeParam && !((IncludeParam) annotation).reverse()) {
							Collections.addAll(includes, ((IncludeParam) annotation).allow());
						}
					}
				}
			}
		}
		
		return includes;
	}
}
