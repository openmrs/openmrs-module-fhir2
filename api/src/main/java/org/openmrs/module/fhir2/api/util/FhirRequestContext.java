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

import javax.annotation.Nonnull;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import lombok.AllArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Carries details of the current FHIR request that the web layer captures and the API layer may
 * consult, without threading them through every resource provider, service and translator.
 * <ul>
 * <li>The {@code _profile} values, which {@code BaseCompositeFhirService} uses to route a search to
 * a specific {@link org.openmrs.module.fhir2.api.handler.FhirResourceHandler handler}. They are
 * recorded against the resource type being searched, because {@code _profile} applies only to that
 * type: searches for other types that run on the same thread, such as those resolving
 * {@code _revinclude}, must not be routed by it.
 * <li>The {@link ElementSelection} implied by {@code _summary} or {@code _elements}, which
 * translators may consult through {@link #isElementRequested(String, String)} to skip work whose
 * output would not be sent to the client.
 * </ul>
 * A request-scoped holder is used because both must work for <em>any</em> resource type, including
 * one an external module has added, without that resource's provider knowing about them.
 * <p>
 * Callers outside an HTTP request (another module invoking a service directly) see no profiles and
 * every element requested, unless they populate this holder themselves around the call, clearing it
 * afterwards.
 */
@Component
public class FhirRequestContext {
	
	private final ThreadLocal<RequestedProfiles> requestedProfiles = new ThreadLocal<>();
	
	private final ThreadLocal<ElementSelection> elementSelection = new ThreadLocal<>();
	
	/**
	 * The profiles requested by the current request for the given resource type, in the order they were
	 * supplied.
	 *
	 * @param resourceType the FHIR resource type being searched, e.g. {@code "Encounter"}
	 * @return the requested profile URLs, or an empty set when none were requested for that type
	 */
	@Nonnull
	public Set<String> getRequestedProfiles(String resourceType) {
		RequestedProfiles requested = requestedProfiles.get();
		if (requested == null || !requested.resourceType.equals(resourceType)) {
			return Collections.emptySet();
		}
		
		return requested.profiles;
	}
	
	/**
	 * Records the profiles requested by the current request, replacing any previous value. A
	 * {@code null} resource type or {@code null} or empty profiles clears them.
	 */
	public void setRequestedProfiles(String resourceType, Collection<String> profiles) {
		if (resourceType == null || profiles == null || profiles.isEmpty()) {
			requestedProfiles.remove();
			return;
		}
		
		requestedProfiles
		        .set(new RequestedProfiles(resourceType, Collections.unmodifiableSet(new LinkedHashSet<>(profiles))));
	}
	
	/**
	 * Whether the response to the current request will include the named top-level element of the given
	 * resource type. A translator may skip building an element for which this returns {@code false};
	 * the result is {@code true} whenever that is not certain, so a translator that ignores this method
	 * behaves correctly.
	 *
	 * @param resourceType the FHIR resource type, e.g. {@code "Patient"}
	 * @param elementName the R4 name of a top-level element of that type, without any {@code [x]}
	 *            suffix, e.g. {@code "telecom"} or {@code "deceased"}
	 */
	public boolean isElementRequested(String resourceType, String elementName) {
		ElementSelection selection = elementSelection.get();
		return selection == null || selection.isRequested(resourceType, elementName);
	}
	
	/** The element selection for the current request, or {@code null} if every element is requested. */
	public ElementSelection getElementSelection() {
		return elementSelection.get();
	}
	
	/**
	 * Records the element selection for the current request, replacing any previous value. A
	 * {@code null} selection means every element is requested.
	 */
	public void setElementSelection(ElementSelection selection) {
		if (selection == null) {
			elementSelection.remove();
		} else {
			elementSelection.set(selection);
		}
	}
	
	/** Discards everything held for the current thread. */
	public void clear() {
		requestedProfiles.remove();
		elementSelection.remove();
	}
	
	@AllArgsConstructor
	private static final class RequestedProfiles {
		
		private final String resourceType;
		
		private final Set<String> profiles;
	}
}
