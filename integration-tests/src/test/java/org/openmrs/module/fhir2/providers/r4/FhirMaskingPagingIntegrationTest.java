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
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import java.io.Serializable;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import lombok.AccessLevel;
import lombok.Getter;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.OpenmrsObject;
import org.openmrs.security.AuthorizationRules;
import org.openmrs.security.DomainObjectAuthorizationRule;
import org.openmrs.security.OpenmrsPermissionEvaluator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;

/**
 * Paging a search a {@link DomainObjectAuthorizationRule} has taken rows out of, through the real
 * servlet: every page fetched over HTTP, every {@code next} link followed as a client would.
 * <p>
 * The count a page is split by comes from the query, which cannot ask the rules, so what it says
 * and what a page contains stop agreeing as soon as a rule refuses anything. These walk the whole
 * search to the end and check that the disagreement costs nothing: no row the caller may read is
 * skipped, none is served twice, and the walk ends.
 */
public class FhirMaskingPagingIntegrationTest extends BaseFhirR4IntegrationTest<PatientFhirResourceProvider, Patient> {
	
	private static final String[] PATIENT_SEARCH_DATA_FILES = {
	        "org/openmrs/module/fhir2/api/dao/impl/FhirPatientDaoImplTest_initial_data.xml",
	        "org/openmrs/module/fhir2/api/dao/impl/FhirPatientDaoImplTest_address_data.xml" };
	
	private static final String SEARCH = "/Patient?_count=2&_sort=given";
	
	/** Enough to walk any search this dataset can produce, and few enough that a loop fails fast. */
	private static final int PAGE_LIMIT = 50;
	
	@Getter(AccessLevel.PUBLIC)
	@Autowired
	private PatientFhirResourceProvider resourceProvider;
	
	@Autowired
	private OpenmrsPermissionEvaluator evaluator;
	
	private RefusingRule rule;
	
	@BeforeEach
	@Override
	public void setup() throws Exception {
		super.setup();
		
		for (String searchData : PATIENT_SEARCH_DATA_FILES) {
			executeDataSet(searchData);
		}
		
		// registered refusing nothing, so the walk below is the unfiltered one and the comparison is against
		// the same server with the same rule in place
		rule = new RefusingRule();
		AuthorizationRules.register(evaluator, rule);
	}
	
	@AfterEach
	public void unregisterRule() {
		AuthorizationRules.unregister(evaluator, rule);
	}
	
	@Test
	public void shouldServeEveryPermittedRowExactlyOnceWhenARuleRefusesOneOnTheFirstPage() throws Exception {
		List<String> all = walk();
		assertThat(all.size(), greaterThan(4));
		
		// the second row of the first page, so the first page comes back short
		rule.deniedUuid = all.get(1);
		
		List<String> walked = walk();
		
		assertThat(walked, not(hasItem(rule.deniedUuid)));
		assertThat(new HashSet<>(walked).size(), equalTo(walked.size()));
		assertThat(walked, containsInAnyOrder(without(all, rule.deniedUuid).toArray(new String[0])));
	}
	
	/**
	 * The case the old refusal-keyed total got wrong: nothing is refused until the walk is well past
	 * the first page.
	 */
	@Test
	public void shouldServeEveryPermittedRowExactlyOnceWhenARuleRefusesOneOnTheLastPage() throws Exception {
		List<String> all = walk();
		
		rule.deniedUuid = all.get(all.size() - 1);
		
		List<String> walked = walk();
		
		assertThat(walked, not(hasItem(rule.deniedUuid)));
		assertThat(new HashSet<>(walked).size(), equalTo(walked.size()));
		assertThat(walked, containsInAnyOrder(without(all, rule.deniedUuid).toArray(new String[0])));
	}
	
	/**
	 * A page with nothing left on it still has to lead somewhere: without the omitted count reported to
	 * HAPI it would be the last page a client could reach.
	 */
	@Test
	public void shouldStillOfferANextLinkFromAPageWhoseEveryRowWasRefused() throws Exception {
		List<String> all = walk();
		
		rule.deniedPair = new String[] { all.get(0), all.get(1) };
		
		List<String> walked = walk();
		
		assertThat(walked, not(hasItem(all.get(0))));
		assertThat(walked, not(hasItem(all.get(1))));
		assertThat(walked.size(), equalTo(all.size() - 2));
	}
	
	/**
	 * Walks the search to its end over HTTP, following {@code next} exactly as a client would.
	 *
	 * @return the id of every patient served, in the order served
	 */
	private List<String> walk() throws Exception {
		List<String> ids = new ArrayList<>();
		
		MockHttpServletResponse response = get(SEARCH).accept(FhirMediaTypes.JSON).go();
		assertThat(response, isOk());
		
		Bundle bundle = readBundleResponse(response);
		int pages = 1;
		
		while (true) {
			assertThat(bundle.getType(), equalTo(Bundle.BundleType.SEARCHSET));
			// the interceptor takes it out whenever a rule is registered, which it is for every test here
			assertThat(bundle.hasTotal(), is(false));
			
			bundle.getEntry().stream().map(Bundle.BundleEntryComponent::getResource).filter(r -> r instanceof Patient)
			        .forEach(r -> ids.add(r.getIdElement().getIdPart()));
			
			Bundle.BundleLinkComponent next = bundle.getLink("next");
			if (next == null) {
				return ids;
			}
			
			// a next link that never runs out is the failure this guards against, not a reason to stop
			assertThat("the search paged past " + PAGE_LIMIT + " pages", pages, org.hamcrest.Matchers.lessThan(PAGE_LIMIT));
			pages++;
			
			response = get("?" + new URL(next.getUrl()).getQuery()).accept(FhirMediaTypes.JSON).go();
			assertThat(response, isOk());
			bundle = readBundleResponse(response);
		}
	}
	
	private List<String> without(List<String> ids, String excluded) {
		List<String> remaining = new ArrayList<>(ids);
		remaining.remove(excluded);
		return remaining;
	}
	
	/**
	 * Refuses one patient, or a pair of them, for the duration of a test. Local to this test rather
	 * than contributed as a bean: a declared rule would change which path a read takes in every other
	 * integration test even while refusing nothing.
	 */
	private static class RefusingRule implements DomainObjectAuthorizationRule {
		
		String deniedUuid;
		
		String[] deniedPair;
		
		@Override
		public Class<?> getTargetType() {
			return org.openmrs.Patient.class;
		}
		
		@Override
		public boolean isAuthorized(Authentication authentication, Object targetDomainObject, Object permission) {
			if (!(targetDomainObject instanceof OpenmrsObject)) {
				return true;
			}
			
			String uuid = ((OpenmrsObject) targetDomainObject).getUuid();
			if (deniedUuid != null && deniedUuid.equals(uuid)) {
				return false;
			}
			
			if (deniedPair != null) {
				for (String denied : deniedPair) {
					if (denied.equals(uuid)) {
						return false;
					}
				}
			}
			
			return true;
		}
		
		@Override
		public boolean isAuthorized(Authentication authentication, Serializable targetId, Class<?> targetType,
		        Object permission) {
			return true;
		}
	}
}
