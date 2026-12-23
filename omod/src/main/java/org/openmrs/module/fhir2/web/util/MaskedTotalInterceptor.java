/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.web.util;

import ca.uhn.fhir.interceptor.api.Hook;
import ca.uhn.fhir.interceptor.api.Interceptor;
import ca.uhn.fhir.interceptor.api.Pointcut;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;

/**
 * Removes {@code Bundle.total} from a response where a
 * {@link org.openmrs.security.DomainObjectAuthorizationRule} could have kept rows out of it.
 * <p>
 * The count comes from the query, and the query cannot ask the rules, so a bundle a rule has
 * filtered would otherwise state a total counting rows it does not contain - and on a search whose
 * refused rows all fall on a later page, state it while still looking consistent.
 * {@code Bundle.total} is 0..1, so saying nothing is available where saying something wrong is not.
 * <p>
 * Done here rather than by returning null from {@code SearchQueryBundleProvider.size()}, because
 * that count is load-bearing: {@code TwoSearchQueryBundleProvider} splits pages between its two
 * children by their sizes and reports {@code Integer.MAX_VALUE} when either is unknown, and HAPI
 * decides the next link from the size it is given. Stripping the number on the way out leaves all
 * of that working on honest counts and removes only what the client is told.
 * <p>
 * Keyed on any rule being registered rather than on a refusal actually seen, which is what
 * {@code Authorize.hasRules()} made possible (TRUNK-6913). A refusal seen is a property of the page
 * being served rather than of the search: page one would report the unfiltered count and page three
 * none. {@link SummaryInterceptor} also turns {@code _summary=count} into {@code _count=1}, so a
 * count-only request fetches a single row - almost never the refused one - and would be told
 * exactly the number the refusal was meant to withhold. The cost of the stronger key is that an
 * installation with a rule that refuses nothing is told no total either.
 */
@Interceptor(order = FhirConstants.BUILT_IN_INTERCEPTOR_ORDER)
public class MaskedTotalInterceptor {
	
	@Hook(Pointcut.SERVER_OUTGOING_RESPONSE)
	public boolean handleOutgoingResponse(IBaseResource responseResource) {
		if (responseResource == null || !totalCouldBeWrong()) {
			return true;
		}
		
		// the R3 servlet serves dstu3 bundles and the R4 servlet r4 ones; anything else carries no total
		if (responseResource instanceof org.hl7.fhir.r4.model.Bundle) {
			((org.hl7.fhir.r4.model.Bundle) responseResource).setTotalElement(null);
		} else if (responseResource instanceof org.hl7.fhir.dstu3.model.Bundle) {
			((org.hl7.fhir.dstu3.model.Bundle) responseResource).setTotalElement(null);
		}
		
		return true;
	}
	
	/**
	 * Whether a rule could have removed a row this response counted. Its own method so that a test can
	 * exercise what this does to a bundle without standing up a service context to answer it.
	 */
	protected boolean totalCouldBeWrong() {
		return FhirMaskingUtils.hasRules();
	}
}
