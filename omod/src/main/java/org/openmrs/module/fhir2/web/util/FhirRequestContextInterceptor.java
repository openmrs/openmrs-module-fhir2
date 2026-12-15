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

import static lombok.AccessLevel.PROTECTED;
import static lombok.AccessLevel.PUBLIC;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.FhirVersionEnum;
import ca.uhn.fhir.interceptor.api.Hook;
import ca.uhn.fhir.interceptor.api.Interceptor;
import ca.uhn.fhir.interceptor.api.Pointcut;
import ca.uhn.fhir.rest.api.Constants;
import ca.uhn.fhir.rest.api.RestOperationTypeEnum;
import ca.uhn.fhir.rest.api.server.RequestDetails;
import ca.uhn.fhir.rest.server.RestfulServerUtils;
import ca.uhn.fhir.rest.server.method.ElementsParameter;
import lombok.Getter;
import lombok.Setter;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.util.ElementSelection;
import org.openmrs.module.fhir2.api.util.FhirRequestContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Populates the {@link FhirRequestContext} from each incoming request and clears it once the
 * request is done.
 * <p>
 * {@code _profile} is captured here because HAPI skips underscore-prefixed parameters other than
 * {@code _id}, {@code _include} and {@code _revinclude} when matching a request to a
 * {@code @Search} method, so it never reaches a resource provider.
 * <p>
 * The {@link ElementSelection} implied by {@code _summary} and {@code _elements} is captured only
 * for reads, searches and search pages on an R4 server. Other operations translate whole resources
 * for their own purposes (an update or patch translates the stored resource before applying the
 * change), and R3 element names do not always match those of the R4 resources the translators
 * build. A page is encoded with the parameters of its own request, which HAPI's paging links do not
 * carry {@code _summary} into, so each page's selection comes from that request; the elements a
 * search's {@code _include}s need are added by {@code SearchQueryBundleProvider}, which keeps them.
 */
@Component
@Interceptor(order = FhirConstants.BUILT_IN_INTERCEPTOR_ORDER)
public class FhirRequestContextInterceptor {
	
	private static final Set<RestOperationTypeEnum> ELEMENT_SELECTING_OPERATIONS = EnumSet.of(RestOperationTypeEnum.READ,
	    RestOperationTypeEnum.VREAD, RestOperationTypeEnum.SEARCH_TYPE, RestOperationTypeEnum.GET_PAGE);
	
	@Getter(PROTECTED)
	@Setter(value = PUBLIC, onMethod_ = @Autowired)
	private FhirRequestContext fhirRequestContext;
	
	@Hook(Pointcut.SERVER_INCOMING_REQUEST_POST_PROCESSED)
	public void captureRequestContext(RequestDetails requestDetails) {
		fhirRequestContext.setRequestedProfiles(requestDetails.getResourceName(), requestedProfiles(requestDetails));
		fhirRequestContext.setElementSelection(elementSelection(requestDetails));
	}
	
	/**
	 * Clears the context once the request is done. Bound to {@code SERVER_PROCESSING_COMPLETED} rather
	 * than {@code SERVER_PROCESSING_COMPLETED_NORMALLY} because it fires whether or not the request
	 * succeeded; a failed request must not leave anything behind on a pooled thread for the next
	 * request to pick up.
	 */
	@Hook(Pointcut.SERVER_PROCESSING_COMPLETED)
	public void clearRequestContext(RequestDetails requestDetails) {
		fhirRequestContext.clear();
	}
	
	/**
	 * Reads the {@code _profile} values off the request. Repeated parameters and comma-separated values
	 * are flattened together: routing treats every profile the client mentioned as a candidate handler,
	 * so the AND/OR distinction FHIR draws for content filtering does not apply. Modified forms such as
	 * {@code _profile:below} are not recognised and are left to be handled as ordinary unsupported
	 * parameters.
	 */
	private static Set<String> requestedProfiles(RequestDetails requestDetails) {
		String[] values = requestDetails.getParameters().get(Constants.PARAM_PROFILE);
		
		if (values == null || values.length == 0) {
			return Collections.emptySet();
		}
		
		Set<String> profiles = new LinkedHashSet<>();
		for (String value : values) {
			if (value == null) {
				continue;
			}
			
			for (String profile : value.split(",")) {
				String trimmed = profile.trim();
				if (!trimmed.isEmpty()) {
					profiles.add(trimmed);
				}
			}
		}
		
		return profiles;
	}
	
	/**
	 * Uses HAPI's own parameter parsing, so the selection agrees with what HAPI's encoder will drop,
	 * including its handling of the server's {@code ElementsSupportEnum} setting.
	 */
	private static ElementSelection elementSelection(RequestDetails requestDetails) {
		FhirContext fhirContext = requestDetails.getServer().getFhirContext();
		if (fhirContext.getVersion().getVersion() != FhirVersionEnum.R4
		        || !ELEMENT_SELECTING_OPERATIONS.contains(requestDetails.getRestOperationType())) {
			return null;
		}
		
		return ElementSelection.fromRequest(fhirContext, requestDetails.getResourceName(),
		    RestfulServerUtils.determineSummaryMode(requestDetails),
		    ElementsParameter.getElementsValueOrNull(requestDetails, false));
	}
}
