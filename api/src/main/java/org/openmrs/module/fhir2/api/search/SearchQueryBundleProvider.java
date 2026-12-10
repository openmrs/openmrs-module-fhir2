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
import java.util.stream.Collectors;

import ca.uhn.fhir.model.primitive.InstantDt;
import ca.uhn.fhir.rest.api.server.IBundleProvider;
import ca.uhn.fhir.rest.server.method.ResponsePage;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.instance.model.api.IPrimitiveType;
import org.openmrs.Auditable;
import org.openmrs.OpenmrsObject;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirGlobalPropertyService;
import org.openmrs.module.fhir2.api.dao.FhirDao;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.OpenmrsFhirTranslator;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;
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
	
	/**
	 * Whether a rule has refused a row this provider served, so {@link #size()} stops reporting a total
	 * the filtering has made wrong. Transient like the cached size: a deserialized provider re-runs the
	 * query, and the rules are re-asked for whoever is reading it then.
	 */
	private transient boolean refusedAny;
	
	private final SearchQueryInclude<U> searchQueryInclude;
	
	public SearchQueryBundleProvider(SearchParameterMap searchParameterMap, FhirDao<T> dao,
	    OpenmrsFhirTranslator<T, U> translator, FhirGlobalPropertyService globalPropertyService,
	    SearchQueryInclude<U> searchQueryInclude) {
		this.dao = dao;
		this.published = InstantDt.withCurrentTime();
		this.searchParameterMap = searchParameterMap;
		this.translator = translator;
		this.uuid = FhirUtils.newUuid();
		this.globalPropertyService = globalPropertyService;
		this.searchQueryInclude = searchQueryInclude;
	}
	
	/**
	 * The overload taking a {@link ResponsePage.ResponsePageBuilder}, so the rows this drops are
	 * reported rather than merely missing. HAPI adds a next link only to a page of exactly
	 * {@code _count} entries unless it is told how many were left out, so a single refused row on the
	 * first page would otherwise strand a client on it with the rest of what it may read unreachable.
	 */
	@Transactional(readOnly = true)
	@Override
	@Nonnull
	public List<IBaseResource> getResources(int fromIndex, int toIndex,
	        @Nonnull ResponsePage.ResponsePageBuilder pageBuilder) {
		searchParameterMap.setFromIndex(fromIndex);
		searchParameterMap.setToIndex(toIndex);
		
		List<T> searchResults = dao.getSearchResults(searchParameterMap);
		
		// Dropped rather than replaced by a mask, which is what Authorize.maskIfDenied(Collection) would
		// give. A mask answers every getter with emptiness, so translating one yields a resource with
		// neither a status nor a code and an id that resolves to nothing - invalid against its own profile,
		// and a bundle entry a client cannot do anything with. How many went is reported to HAPI below.
		// Unconditional, rather than asked first whether any rule is registered: Authorize already
		// short-circuits on that, and it is the only place that can answer it - the rules it consults are
		// held by the evaluator, which a module contributes beans to but a test can also add to directly.
		List<T> permitted = searchResults.stream().filter(result -> !FhirMaskingUtils.isRefused(result))
		        .collect(Collectors.toList());
		if (permitted.size() != searchResults.size()) {
			refusedAny = true;
		}
		
		List<U> resources = translator.toFhirResources(permitted);
		
		// Not asked at all for an empty page, rather than asked with an empty id list: a revinclude query
		// built from no ids carries no constraint, so a page whose every row was refused would answer with
		// every candidate in the database, unpaged. Reachable now that a page can come back empty.
		Set<IBaseResource> includedResources = resources.isEmpty() ? Collections.emptySet()
		        : searchQueryInclude.getIncludedResources(resources, this.searchParameterMap);
		
		List<IBaseResource> resultList = new ArrayList<>(resources.size() + includedResources.size());
		resultList.addAll(resources);
		resultList.addAll(includedResources);
		
		pageBuilder.setOmittedResourceCount(searchResults.size() - permitted.size());
		pageBuilder.setIncludedResourceCount(includedResources.size());
		
		return resultList;
	}
	
	@Override
	public Integer preferredPageSize() {
		if (pageSize == null) {
			pageSize = globalPropertyService.getGlobalPropertyAsInteger(FhirConstants.OPENMRS_FHIR_DEFAULT_PAGE_SIZE, 10);
		}
		
		return pageSize;
	}
	
	/**
	 * Null - which HAPI renders as a bundle with no {@code total} - once a rule has refused a row this
	 * provider served, because the count comes from the query and the query cannot ask the rules.
	 * Reporting it would state a total counting rows
	 * {@link #getResources(int, int, ResponsePage.ResponsePageBuilder)} removed, and
	 * {@code Bundle.total} is 0..1, so saying nothing is available where saying something wrong is not.
	 * Paging itself does not depend on this: the omitted count reported per page is what keeps the next
	 * link right.
	 * <p>
	 * Keyed on a refusal actually seen rather than on rules merely being registered, so an installation
	 * whose rules refuse nothing keeps its exact count. The cost is order: a caller that reads the
	 * total before the first page is served still gets the unfiltered count, since nothing has asked
	 * the rules yet. Core's paged searches have the same gap (TRUNK-6808), and closing it properly
	 * needs the count itself to be rule-aware rather than corrected afterwards.
	 */
	@Override
	@Nullable
	public Integer size() {
		if (refusedAny) {
			return null;
		}
		
		if (size == null) {
			size = dao.getSearchResultsCount(searchParameterMap);
		}
		return size;
	}
}
