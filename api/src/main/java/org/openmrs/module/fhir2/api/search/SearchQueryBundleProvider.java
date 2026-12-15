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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

import ca.uhn.fhir.model.api.Include;
import ca.uhn.fhir.model.primitive.InstantDt;
import ca.uhn.fhir.rest.api.server.IBundleProvider;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.instance.model.api.IPrimitiveType;
import org.openmrs.Auditable;
import org.openmrs.OpenmrsObject;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirGlobalPropertyService;
import org.openmrs.module.fhir2.api.dao.FhirDao;
import org.openmrs.module.fhir2.api.search.param.PropParam;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.OpenmrsFhirTranslator;
import org.openmrs.module.fhir2.api.util.ElementSelection;
import org.openmrs.module.fhir2.api.util.FhirRequestContext;
import org.openmrs.module.fhir2.api.util.FhirUtils;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
public class SearchQueryBundleProvider<T extends OpenmrsObject & Auditable, U extends IBaseResource> implements IBundleProvider, Serializable {
	
	private static final long serialVersionUID = 4L;
	
	private final FhirDao<T> dao;
	
	@Getter
	private final IPrimitiveType<Date> published;
	
	private final SearchParameterMap searchParameterMap;
	
	private final OpenmrsFhirTranslator<T, U> translator;
	
	@Getter
	private final String uuid;
	
	private final FhirGlobalPropertyService globalPropertyService;
	
	private transient Integer pageSize;
	
	private transient Integer size;
	
	private final SearchQueryInclude<U> searchQueryInclude;
	
	private final transient FhirRequestContext fhirRequestContext;
	
	public SearchQueryBundleProvider(SearchParameterMap searchParameterMap, FhirDao<T> dao,
	    OpenmrsFhirTranslator<T, U> translator, FhirGlobalPropertyService globalPropertyService,
	    SearchQueryInclude<U> searchQueryInclude) {
		this(searchParameterMap, dao, translator, globalPropertyService, searchQueryInclude, null);
	}
	
	/**
	 * @param fhirRequestContext the context whose element selection is widened, while each page is
	 *            fetched, by the elements this search's {@code _include}s read; {@code null} if there
	 *            is none
	 */
	public SearchQueryBundleProvider(SearchParameterMap searchParameterMap, FhirDao<T> dao,
	    OpenmrsFhirTranslator<T, U> translator, FhirGlobalPropertyService globalPropertyService,
	    SearchQueryInclude<U> searchQueryInclude, FhirRequestContext fhirRequestContext) {
		this.dao = dao;
		this.published = InstantDt.withCurrentTime();
		this.searchParameterMap = searchParameterMap;
		this.translator = translator;
		this.uuid = FhirUtils.newUuid();
		this.globalPropertyService = globalPropertyService;
		this.searchQueryInclude = searchQueryInclude;
		this.fhirRequestContext = fhirRequestContext;
	}
	
	@Transactional(readOnly = true)
	@Override
	@Nonnull
	public List<IBaseResource> getResources(int fromIndex, int toIndex) {
		ElementSelection selection = fhirRequestContext == null ? null : fhirRequestContext.getElementSelection();
		Set<Include> includes = getIncludes();
		if (selection == null || includes.isEmpty()) {
			return fetchResources(fromIndex, toIndex);
		}
		
		// the includes are resolved from the translated resources, so whatever they read must be built
		fhirRequestContext.setElementSelection(selection.withElementsReadBy(includes));
		try {
			return fetchResources(fromIndex, toIndex);
		}
		finally {
			fhirRequestContext.setElementSelection(selection);
		}
	}
	
	private List<IBaseResource> fetchResources(int fromIndex, int toIndex) {
		searchParameterMap.setFromIndex(fromIndex);
		searchParameterMap.setToIndex(toIndex);
		
		List<U> resources = translator.toFhirResources(dao.getSearchResults(searchParameterMap));
		
		Set<IBaseResource> includedResources = searchQueryInclude.getIncludedResources(resources, this.searchParameterMap);
		
		List<IBaseResource> resultList = new ArrayList<>(resources.size() + includedResources.size());
		resultList.addAll(resources);
		resultList.addAll(includedResources);
		
		return resultList;
	}
	
	@SuppressWarnings("unchecked")
	private Set<Include> getIncludes() {
		List<PropParam<Object>> includeParams = searchParameterMap.getParameters(FhirConstants.INCLUDE_SEARCH_HANDLER);
		if (includeParams.isEmpty() || includeParams.get(0).getParam() == null) {
			return Collections.emptySet();
		}
		
		return (Set<Include>) includeParams.get(0).getParam();
	}
	
	@Override
	public Integer preferredPageSize() {
		if (pageSize == null) {
			pageSize = globalPropertyService.getGlobalPropertyAsInteger(FhirConstants.OPENMRS_FHIR_DEFAULT_PAGE_SIZE, 10);
		}
		
		return pageSize;
	}
	
	@Override
	@Nullable
	public Integer size() {
		if (size == null) {
			size = dao.getSearchResultsCount(searchParameterMap);
		}
		return size;
	}
}
