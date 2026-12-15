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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.model.api.Include;
import ca.uhn.fhir.rest.api.SummaryEnum;
import org.junit.Test;

public class ElementSelectionTest {
	
	private static final FhirContext FHIR_CONTEXT = FhirContext.forR4Cached();
	
	private static final Set<SummaryEnum> NO_SUMMARY = Collections.singleton(SummaryEnum.FALSE);
	
	@Test
	public void shouldRequestEverythingWithoutSummaryOrElements() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY, null);
		
		assertThat(selection.isRequested("Patient", "extension"), is(true));
	}
	
	@Test
	public void shouldRequestOnlySummaryElementsForSummaryTrue() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient",
		    Collections.singleton(SummaryEnum.TRUE), null);
		
		assertThat(selection.isRequested("Patient", "name"), is(true));
		assertThat(selection.isRequested("Patient", "deceased"), is(true));
		assertThat(selection.isRequested("Patient", "extension"), is(false));
		assertThat(selection.isRequested("Patient", "photo"), is(false));
		assertThat(selection.isRequested("Patient", "meta"), is(true));
	}
	
	/** The narrative is generated from the data elements while the response is serialized. */
	@Test
	public void shouldRequestEverythingForSummaryModesThatEncodeTheNarrative() {
		for (SummaryEnum mode : EnumSet.of(SummaryEnum.TEXT, SummaryEnum.DATA, SummaryEnum.COUNT)) {
			ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", Collections.singleton(mode),
			    null);
			
			assertThat(mode.name(), selection.isRequested("Patient", "photo"), is(true));
		}
	}
	
	@Test
	public void shouldRequestOnlyTheNamedElementsOfTheRequestedType() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
		    Arrays.asList("name", "birthDate"));
		
		assertThat(selection.isRequested("Patient", "name"), is(true));
		assertThat(selection.isRequested("Patient", "birthDate"), is(true));
		assertThat(selection.isRequested("Patient", "telecom"), is(false));
		assertThat(selection.isRequested("Patient", "id"), is(true));
		assertThat(selection.isRequested("Patient", "meta"), is(true));
	}
	
	@Test
	public void shouldRequestEverythingOfOtherTypes() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
		    Collections.singletonList("name"));
		
		assertThat(selection.isRequested("Observation", "value"), is(true));
	}
	
	@Test
	public void shouldRequestEverythingWhenTheNarrativeIsRequested() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
		    Collections.singletonList("text"));
		
		assertThat(selection.isRequested("Patient", "telecom"), is(true));
	}
	
	@Test
	public void shouldRequestTheFirstElementOfANestedPath() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
		    Collections.singletonList("name.family"));
		
		assertThat(selection.isRequested("Patient", "name"), is(true));
		assertThat(selection.isRequested("Patient", "telecom"), is(false));
	}
	
	@Test
	public void shouldScopeQualifiedElementsToTheirType() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
		    Arrays.asList("Observation.code", "Encounter"));
		
		assertThat(selection.isRequested("Observation", "code"), is(true));
		assertThat(selection.isRequested("Observation", "value"), is(false));
		assertThat(selection.isRequested("Encounter", "participant"), is(true));
		assertThat(selection.isRequested("Patient", "telecom"), is(true));
	}
	
	@Test
	public void shouldApplyUnqualifiedElementsToEveryTypeWhenTheRequestHasNone() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, null, NO_SUMMARY,
		    Collections.singletonList("subject"));
		
		assertThat(selection.isRequested("Observation", "subject"), is(true));
		assertThat(selection.isRequested("Observation", "value"), is(false));
		assertThat(selection.isRequested("Encounter", "participant"), is(false));
	}
	
	@Test
	public void shouldRequestAnElementExtendedByARequestedNameAsHapiDoes() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Encounter", NO_SUMMARY,
		    Collections.singletonList("classHistory"));
		
		assertThat(selection.isRequested("Encounter", "class"), is(true));
		assertThat(selection.isRequested("Encounter", "classHistory"), is(true));
		assertThat(selection.isRequested("Encounter", "status"), is(false));
	}
	
	@Test
	public void shouldNotRequestAnElementThatExtendsARequestedName() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Encounter", NO_SUMMARY,
		    Collections.singletonList("class"));
		
		assertThat(selection.isRequested("Encounter", "classHistory"), is(false));
	}
	
	/** HAPI reads {@code *.name} as {@code Patient.*.name}, encoding every top-level element. */
	@Test
	public void shouldRequestEverythingForAWildcardElement() {
		for (String value : new String[] { "*", "*.name", "*.id", "Patient.*", "Patient.*.identifier" }) {
			ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
			    Collections.singletonList(value));
			
			assertThat(value, selection.isRequested("Patient", "telecom"), is(true));
		}
	}
	
	@Test
	public void shouldNotApplyAWildcardElementToOtherTypes() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient", NO_SUMMARY,
		    Arrays.asList("*.name", "Observation.code"));
		
		assertThat(selection.isRequested("Observation", "value"), is(false));
	}
	
	@Test
	public void shouldRequestEverythingForMandatoryElements() {
		for (String value : new String[] { "(mandatory)", "Observation.(mandatory)" }) {
			ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Observation", NO_SUMMARY,
			    Collections.singletonList(value));
			
			assertThat(value, selection.isRequested("Observation", "code"), is(true));
		}
	}
	
	/** HAPI rejects the combination when it serializes the response. */
	@Test
	public void shouldRequestEverythingWhenSummaryAndElementsAreCombined() {
		ElementSelection selection = ElementSelection.fromRequest(FHIR_CONTEXT, "Patient",
		    Collections.singleton(SummaryEnum.TRUE), Collections.singletonList("name"));
		
		assertThat(selection.isRequested("Patient", "telecom"), is(true));
	}
	
	@Test
	public void shouldRequestTheElementAnIncludeReads() {
		ElementSelection selection = ElementSelection.elements("Encounter", Collections.singletonList("status"))
		        .withElementsReadBy(Collections.singleton(new Include("Encounter:patient")));
		
		assertThat(selection.isRequested("Encounter", "subject"), is(true));
		assertThat(selection.isRequested("Encounter", "participant"), is(false));
		assertThat(selection.isRequested("Encounter", "status"), is(true));
	}
	
	@Test
	public void shouldRequestTheElementAnIncludeReadsWhenItsPathIsACast() {
		ElementSelection selection = ElementSelection.elements("MedicationRequest", Collections.singletonList("status"))
		        .withElementsReadBy(Collections.singleton(new Include("MedicationRequest:medication")));
		
		assertThat(selection.isRequested("MedicationRequest", "medication"), is(true));
		assertThat(selection.isRequested("MedicationRequest", "subject"), is(false));
	}
	
	@Test
	public void shouldRequestTheElementAnIteratedIncludeReadsFromAnotherType() {
		ElementSelection selection = ElementSelection.elements("Observation", Collections.singletonList("status"))
		        .withElementsReadBy(Collections.singleton(new Include("Encounter:part-of", true)));
		
		assertThat(selection.isRequested("Encounter", "partOf"), is(true));
		assertThat(selection.isRequested("Observation", "encounter"), is(false));
	}
	
	@Test
	public void shouldRequestEverythingOfATypeWhoseIncludeCannotBeResolved() {
		for (String include : new String[] { "Observation:related-type", "ProcedureRequest:patient" }) {
			String resourceType = include.substring(0, include.indexOf(':'));
			ElementSelection selection = ElementSelection.elements(resourceType, Collections.singletonList("status"))
			        .withElementsReadBy(Collections.singleton(new Include(include)));
			
			assertThat(include, selection.isRequested(resourceType, "subject"), is(true));
		}
	}
	
	@Test
	public void shouldRequestEverythingForAnIncludeWithoutAResourceType() {
		ElementSelection selection = ElementSelection.elements("Encounter", Collections.singletonList("status"))
		        .withElementsReadBy(Collections.singleton(new Include("*")));
		
		assertThat(selection.isRequested("Encounter", "participant"), is(true));
	}
}
