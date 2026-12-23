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
	 * The overload taking a {@link ResponsePage.ResponsePageBuilder}, so that what this page left out
	 * is reported rather than merely missing. Two things are told to HAPI, and the next link needs
	 * whichever of them applies: how many rows a rule refused, since HAPI otherwise adds a next link
	 * only to a page of exactly {@code _count} entries and a single refused row on the first page would
	 * strand a client there; and how many rows the query actually fetched, which answers whether
	 * another page exists outright.
	 */
	@Transactional(readOnly = true)
	@Override
	@Nonnull
	public List<IBaseResource> getResources(int fromIndex, int toIndex,
	        @Nonnull ResponsePage.ResponsePageBuilder pageBuilder) {
		// Only a page with an end has a row past it. The dao reads both Integer.MAX_VALUE and a negative
		// toIndex as no limit at all - the first is what TwoSearchQueryBundleProvider asks of a child whose
		// size it does not know, the second what the include paths ask for when they want everything - and
		// one past either of those is not an index.
		boolean bounded = toIndex >= 0 && toIndex != Integer.MAX_VALUE;
		int pageSize = toIndex - fromIndex;
		
		searchParameterMap.setFromIndex(fromIndex);
		// One row past the end of the page, so that whether there is a next page is answered by the query
		// rather than guessed from how full this one came back. Without a total HAPI infers it from the
		// page being exactly _count long, which it warns is wrong for a search whose last page happens to
		// be full; given the number of rows actually fetched it compares directly instead.
		searchParameterMap.setToIndex(bounded ? toIndex + 1 : toIndex);
		
		List<T> searchResults = dao.getSearchResults(searchParameterMap);
		
		if (bounded) {
			pageBuilder.setTotalRequestedResourcesFetched(searchResults.size());
			
			// the row past the end was fetched to count it, not to serve it: it belongs to the next page
			if (searchResults.size() > pageSize) {
				searchResults = searchResults.subList(0, pageSize);
			}
		}
		
		// Dropped rather than replaced by a mask, which is what Authorize.maskIfDenied(Collection) would
		// give. A mask answers every getter with emptiness, so translating one yields a resource with
		// neither a status nor a code and an id that resolves to nothing - invalid against its own profile,
		// and a bundle entry a client cannot do anything with. How many went is reported to HAPI below.
		// Unconditional, rather than asked first whether any rule is registered: Authorize already
		// short-circuits on that, and it is the only place that can answer it - the rules it consults are
		// held by the evaluator, which a module contributes beans to but a test can also add to directly.
		List<T> permitted = searchResults.stream().filter(result -> !FhirMaskingUtils.isRefused(result))
		        .collect(Collectors.toList());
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
	 * What the query counts, which is every row a rule might then refuse. Deliberately not corrected
	 * for what {@link #getResources(int, int, ResponsePage.ResponsePageBuilder)} removed, and
	 * deliberately not null where a rule could have removed something, because this count is
	 * load-bearing inside the server: {@link TwoSearchQueryBundleProvider} reads it from each of its
	 * children to decide where a page splits between them, and reports {@code Integer.MAX_VALUE} when
	 * either is unknown; and HAPI decides the next link from it, advancing the next page's offset by
	 * the page size rather than by however many rows survived. An honest count here is what keeps
	 * paging over a filtered search correct.
	 * <p>
	 * What a client is told is a separate question, answered on the way out by
	 * {@code MaskedTotalInterceptor}, which removes {@code Bundle.total} whenever a rule is registered
	 * - the one point at which the count has stopped being load-bearing. Keyed there on rules existing
	 * rather than on a refusal seen, because a refusal seen is not a property of the search but of
	 * which page is being served: page one would report the unfiltered count and page three none.
	 * Worse, {@code SummaryInterceptor} turns {@code _summary=count} into {@code _count=1}, so a
	 * count-only request fetches a single row, almost never the refused one, and would be told exactly
	 * the number the refusal was meant to withhold.
	 * <p>
	 * A count that is both filtered and correct needs the query itself to be rule-aware. Core's paged
	 * searches have the same gap (TRUNK-6808).
	 */
	@Override
	@Nullable
	public Integer size() {
		if (size == null) {
			size = dao.getSearchResultsCount(searchParameterMap);
		}
		return size;
	}
}
