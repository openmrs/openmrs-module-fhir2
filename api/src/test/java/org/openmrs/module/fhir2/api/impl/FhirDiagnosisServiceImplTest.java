/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.impl;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ca.uhn.fhir.rest.api.server.IBundleProvider;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.IdType;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.Diagnosis;
import org.openmrs.module.fhir2.api.dao.FhirDiagnosisDao;
import org.openmrs.module.fhir2.api.search.SearchQuery;
import org.openmrs.module.fhir2.api.search.SearchQueryInclude;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.DiagnosisTranslator;

@RunWith(MockitoJUnitRunner.class)
public class FhirDiagnosisServiceImplTest {
	
	private static final String DIAGNOSIS_UUID = "68d6a4b8-0d6f-4d3b-9e0c-2b3a1f5c7e91";
	
	@Mock
	private FhirDiagnosisDao dao;
	
	@Mock
	private DiagnosisTranslator translator;
	
	@Mock
	private SearchQueryInclude<Condition> searchQueryInclude;
	
	@Mock
	private SearchQuery<Diagnosis, Condition, FhirDiagnosisDao, DiagnosisTranslator, SearchQueryInclude<Condition>> searchQuery;
	
	private FhirDiagnosisServiceImpl diagnosisService;
	
	@Before
	public void setup() {
		diagnosisService = new FhirDiagnosisServiceImpl() {
			
			@Override
			protected void validateObject(Diagnosis object) {
			}
		};
		diagnosisService.setDao(dao);
		diagnosisService.setTranslator(translator);
		diagnosisService.setSearchQuery(searchQuery);
		diagnosisService.setSearchQueryInclude(searchQueryInclude);
	}
	
	@Test
	public void searchDiagnoses_shouldDelegateToSearchQuery() {
		SearchParameterMap theParams = new SearchParameterMap();
		IBundleProvider provider = mock(IBundleProvider.class);
		when(searchQuery.getQueryResults(theParams, dao, translator, searchQueryInclude)).thenReturn(provider);
		
		IBundleProvider result = diagnosisService.searchDiagnoses(theParams);
		assertThat(result, equalTo(provider));
	}
	
	@Test
	public void update_shouldIgnoreTheRequestVersionBecauseDiagnosesDoNotOptIn() {
		Diagnosis diagnosis = new Diagnosis();
		Condition updated = new Condition();
		updated.setId(new IdType("Condition", DIAGNOSIS_UUID, "1"));
		Condition saved = new Condition();
		saved.setId(DIAGNOSIS_UUID);
		saved.getMeta().setVersionId("1796419051000");
		when(dao.get(DIAGNOSIS_UUID)).thenReturn(diagnosis);
		when(translator.toOpenmrsType(diagnosis, updated)).thenReturn(diagnosis);
		when(dao.createOrUpdate(diagnosis)).thenReturn(diagnosis);
		when(translator.toFhirResource(diagnosis)).thenReturn(saved);
		
		Condition result = diagnosisService.update(DIAGNOSIS_UUID, updated);
		
		assertThat(result, equalTo(saved));
		verify(dao).createOrUpdate(diagnosis);
	}
}
