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
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import ca.uhn.fhir.rest.server.method.ResponsePage;
import org.exparity.hamcrest.date.DateMatchers;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.instance.model.api.IPrimitiveType;
import org.hl7.fhir.r4.model.Observation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openmrs.Obs;
import org.openmrs.module.fhir2.api.FhirGlobalPropertyService;
import org.openmrs.module.fhir2.api.dao.FhirObservationDao;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.ObservationTranslator;

@ExtendWith(MockitoExtension.class)
public class SearchQueryBundleProviderTest {
	
	@Mock
	private ObservationTranslator translator;
	
	@Mock
	private FhirObservationDao observationDao;
	
	@Mock
	private FhirGlobalPropertyService globalPropertyService;
	
	@Mock
	private SearchQueryInclude<Observation> searchQueryInclude;
	
	private SearchQueryBundleProvider<Obs, Observation> searchQueryBundleProvider;
	
	@BeforeEach
	public void setup() {
		searchQueryBundleProvider = new SearchQueryBundleProvider<>(new SearchParameterMap(), observationDao, translator,
		        globalPropertyService, searchQueryInclude);
	}
	
	@Test
	public void shouldReturnPreferredPageSize() {
		when(globalPropertyService.getGlobalPropertyAsInteger(anyString(), anyInt())).thenReturn(10);
		
		assertThat(searchQueryBundleProvider.preferredPageSize(), notNullValue());
		assertThat(searchQueryBundleProvider.preferredPageSize(), equalTo(10));
	}
	
	@Test
	public void shouldGetDatePublished() {
		IPrimitiveType<Date> result = searchQueryBundleProvider.getPublished();
		assertThat(result, notNullValue());
		assertThat(result.getValue(), DateMatchers.sameDay(new Date()));
	}
	
	@Test
	public void shouldReturnEmptyListWhenNoResults() {
		when(observationDao.getSearchResults(any())).thenReturn(Collections.emptyList());
		List<IBaseResource> resources = searchQueryBundleProvider.getResources(0, 10);
		assertThat(resources, empty());
	}
	
	@Test
	public void shouldReturnDifferentUuid() {
		assertThat(searchQueryBundleProvider.getUuid(), notNullValue());
		assertThat(searchQueryBundleProvider.getUuid(), not(equalTo(new SearchQueryBundleProvider<>(new SearchParameterMap(),
		        observationDao, translator, globalPropertyService, searchQueryInclude).getUuid())));
	}
	
	/**
	 * The row past the end of the page, which is what lets HAPI answer whether there is a next page
	 * from the query rather than from how full this page came back.
	 */
	@Test
	public void getResources_shouldFetchOneRowBeyondThePageAndReportHowManyArrived() {
		SearchParameterMap theParams = new SearchParameterMap();
		SearchQueryBundleProvider<Obs, Observation> provider = new SearchQueryBundleProvider<>(theParams, observationDao,
		        translator, globalPropertyService, searchQueryInclude);
		
		when(observationDao.getSearchResults(any())).thenReturn(Arrays.asList(new Obs(), new Obs(), new Obs()));
		when(translator.toFhirResources(any())).thenReturn(Arrays.asList(new Observation(), new Observation()));
		
		ResponsePage.ResponsePageBuilder pageBuilder = mock(ResponsePage.ResponsePageBuilder.class);
		
		List<IBaseResource> resources = provider.getResources(0, 2, pageBuilder);
		
		// the query was asked for one more than the page
		assertThat(theParams.getFromIndex(), equalTo(0));
		assertThat(theParams.getToIndex(), equalTo(3));
		
		// which is reported, and does not go out with the page
		verify(pageBuilder).setTotalRequestedResourcesFetched(3);
		assertThat(resources, hasSize(2));
		
		// the extra row is not counted as omitted either: nothing refused it, it simply is not this page
		verify(pageBuilder).setOmittedResourceCount(0);
	}
	
	/**
	 * The unbounded request {@link TwoSearchQueryBundleProvider} makes of a child whose size it does
	 * not know. One past the end of that is not an index, and there is no page for a row to be past.
	 */
	@Test
	public void getResources_shouldNotAskForARowBeyondAnUnboundedRequest() {
		SearchParameterMap theParams = new SearchParameterMap();
		SearchQueryBundleProvider<Obs, Observation> provider = new SearchQueryBundleProvider<>(theParams, observationDao,
		        translator, globalPropertyService, searchQueryInclude);
		
		when(observationDao.getSearchResults(any())).thenReturn(Collections.singletonList(new Obs()));
		
		ResponsePage.ResponsePageBuilder pageBuilder = mock(ResponsePage.ResponsePageBuilder.class);
		
		provider.getResources(0, Integer.MAX_VALUE, pageBuilder);
		
		assertThat(theParams.getToIndex(), equalTo(Integer.MAX_VALUE));
		verify(pageBuilder, never()).setTotalRequestedResourcesFetched(anyInt());
	}
	
	/**
	 * The other unbounded request: the include paths ask for everything with a negative toIndex, which
	 * the dao also reads as no limit. Slicing a page out of that asked for {@code subList(0, -1)}.
	 */
	@Test
	public void getResources_shouldNotSliceAPageOutOfAnEverythingRequest() {
		SearchParameterMap theParams = new SearchParameterMap();
		SearchQueryBundleProvider<Obs, Observation> provider = new SearchQueryBundleProvider<>(theParams, observationDao,
		        translator, globalPropertyService, searchQueryInclude);
		
		when(observationDao.getSearchResults(any())).thenReturn(Arrays.asList(new Obs(), new Obs()));
		when(translator.toFhirResources(any())).thenReturn(Arrays.asList(new Observation(), new Observation()));
		
		List<IBaseResource> resources = provider.getResources(0, -1, mock(ResponsePage.ResponsePageBuilder.class));
		
		assertThat(theParams.getToIndex(), equalTo(-1));
		assertThat(resources, hasSize(2));
	}
}
