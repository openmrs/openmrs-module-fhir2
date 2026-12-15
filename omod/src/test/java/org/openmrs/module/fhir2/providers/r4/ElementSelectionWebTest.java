/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.providers.r4;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Reference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.Concept;
import org.openmrs.Encounter;
import org.openmrs.Obs;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirGlobalPropertyService;
import org.openmrs.module.fhir2.api.FhirObservationService;
import org.openmrs.module.fhir2.api.FhirPatientService;
import org.openmrs.module.fhir2.api.dao.FhirObservationDao;
import org.openmrs.module.fhir2.api.search.SearchQueryBundleProvider;
import org.openmrs.module.fhir2.api.search.SearchQueryIncludeImpl;
import org.openmrs.module.fhir2.api.search.param.ObservationSearchParams;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.ConceptTranslator;
import org.openmrs.module.fhir2.api.translators.EncounterReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationBasedOnReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationCategoryTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationEffectiveDatetimeTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationInterpretationTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationReferenceRangeTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationStatusTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationValueTranslator;
import org.openmrs.module.fhir2.api.translators.PatientReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.impl.ObservationTranslatorImpl;
import org.openmrs.module.fhir2.api.util.FhirRequestContext;
import org.openmrs.module.fhir2.web.servlet.FhirRestServlet;
import org.openmrs.module.fhir2.web.util.FhirRequestContextInterceptor;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Drives {@code _elements} with {@code _include} end to end, through HAPI, the
 * {@link FhirRequestContextInterceptor}, a real {@link SearchQueryBundleProvider} and
 * {@link SearchQueryIncludeImpl}, across a page boundary.
 */
@RunWith(MockitoJUnitRunner.Silent.class)
public class ElementSelectionWebTest extends BaseFhirR4ResourceProviderWebTest<ObservationFhirResourceProvider, Observation> {
	
	private static final String PATIENT_ID = "patient-1";
	
	private final FhirRequestContext requestContext = new FhirRequestContext();
	
	private ConceptTranslator conceptTranslator;
	
	private ObservationFhirResourceProvider resourceProvider;
	
	@Override
	@Before
	@SuppressWarnings("unchecked")
	public void setup() throws javax.servlet.ServletException {
		conceptTranslator = mock(ConceptTranslator.class);
		ObservationStatusTranslator statusTranslator = mock(ObservationStatusTranslator.class);
		lenient().when(statusTranslator.toFhirResource(any())).thenReturn(Observation.ObservationStatus.FINAL);
		PatientReferenceTranslator patientReferenceTranslator = mock(PatientReferenceTranslator.class);
		lenient().when(patientReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("Patient/" + PATIENT_ID));
		EncounterReferenceTranslator<Encounter> encounterReferenceTranslator = mock(EncounterReferenceTranslator.class);
		
		ObservationTranslatorImpl translator = new ObservationTranslatorImpl() {
			
			{
				setConceptTranslator(conceptTranslator);
				setObservationStatusTranslator(statusTranslator);
				setPatientReferenceTranslator(patientReferenceTranslator);
				setEncounterReferenceTranslator(encounterReferenceTranslator);
				setDatetimeTranslator(mock(ObservationEffectiveDatetimeTranslator.class));
				setObservationValueTranslator(mock(ObservationValueTranslator.class));
				setCategoryTranslator(mock(ObservationCategoryTranslator.class));
				setInterpretationTranslator(mock(ObservationInterpretationTranslator.class));
				setReferenceRangeTranslator(mock(ObservationReferenceRangeTranslator.class));
				setBasedOnReferenceTranslator(mock(ObservationBasedOnReferenceTranslator.class));
				setFhirRequestContext(requestContext);
			}
		};
		
		List<Obs> results = Arrays.asList(obs("obs-1"), obs("obs-2"));
		FhirObservationDao dao = mock(FhirObservationDao.class);
		lenient().when(dao.getSearchResults(any())).thenAnswer(invocation -> {
			SearchParameterMap parameters = invocation.getArgument(0);
			return results.subList(parameters.getFromIndex(), Math.min(parameters.getToIndex(), results.size()));
		});
		lenient().when(dao.getSearchResultsCount(any())).thenReturn(results.size());
		
		Patient patient = new Patient();
		patient.setId(PATIENT_ID);
		FhirPatientService patientService = mock(FhirPatientService.class);
		lenient().when(patientService.get(Collections.singleton(PATIENT_ID))).thenReturn(Collections.singletonList(patient));
		SearchQueryIncludeImpl<Observation> searchQueryInclude = new SearchQueryIncludeImpl<Observation>() {
			
			{
				setPatientService(patientService);
			}
		};
		
		FhirGlobalPropertyService globalPropertyService = mock(FhirGlobalPropertyService.class);
		FhirObservationService observationService = mock(FhirObservationService.class);
		lenient().when(observationService.searchForObservations(any()))
		        .thenAnswer(invocation -> new SearchQueryBundleProvider<>(
		                ((ObservationSearchParams) invocation.getArgument(0)).toSearchParameterMap(), dao, translator,
		                globalPropertyService, searchQueryInclude, requestContext));
		
		resourceProvider = new ObservationFhirResourceProvider();
		resourceProvider.setObservationService(observationService);
		
		super.setup();
	}
	
	@Override
	public ObservationFhirResourceProvider getResourceProvider() {
		return resourceProvider;
	}
	
	@Override
	public FhirRestServlet getRestfulServer() {
		FhirRequestContextInterceptor interceptor = new FhirRequestContextInterceptor();
		interceptor.setFhirRequestContext(requestContext);
		
		return new FhirRestServlet() {
			
			@Override
			public void setFhirRequestContextInterceptor(FhirRequestContextInterceptor ignored) {
				// share the context the translator reads from
				super.setFhirRequestContextInterceptor(interceptor);
			}
		};
	}
	
	@Test
	public void shouldIncludeResourcesReferencedByElementsTheResponseOmitsOnEveryPage() throws Exception {
		// given
		MockHttpServletResponse first = get("/Observation?_elements=status&_include=Observation:patient&_count=1")
		        .accept(FhirMediaTypes.JSON).go();
		assertThat(first, isOk());
		Bundle firstPage = readBundleResponse(first);
		Bundle.BundleLinkComponent next = firstPage.getLink("next");
		assertThat(next, notNullValue());
		
		// when
		String nextUrl = next.getUrl();
		MockHttpServletResponse second = get(nextUrl.substring(nextUrl.indexOf('?'))).accept(FhirMediaTypes.JSON).go();
		
		// then
		assertThat(second, isOk());
		assertThat(entryTypes(firstPage), contains(FhirConstants.OBSERVATION, FhirConstants.PATIENT));
		assertThat(entryTypes(readBundleResponse(second)), contains(FhirConstants.OBSERVATION, FhirConstants.PATIENT));
		verify(conceptTranslator, never()).toFhirResource(any());
	}
	
	private static Obs obs(String uuid) {
		Obs obs = new Obs();
		obs.setUuid(uuid);
		obs.setConcept(new Concept());
		obs.setPerson(new org.openmrs.Patient());
		return obs;
	}
	
	private static List<String> entryTypes(Bundle bundle) {
		return bundle.getEntry().stream().map(entry -> entry.getResource().fhirType()).collect(Collectors.toList());
	}
}
