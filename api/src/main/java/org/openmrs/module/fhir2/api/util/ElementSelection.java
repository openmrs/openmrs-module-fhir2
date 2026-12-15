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

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ca.uhn.fhir.context.BaseRuntimeChildDefinition;
import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.RuntimeResourceDefinition;
import ca.uhn.fhir.context.RuntimeSearchParam;
import ca.uhn.fhir.model.api.Include;
import ca.uhn.fhir.parser.DataFormatException;
import ca.uhn.fhir.rest.api.SummaryEnum;
import org.apache.commons.lang3.StringUtils;

/**
 * Which top-level elements of each resource type a response will include, as determined by
 * {@code _summary} and {@code _elements}. HAPI applies those parameters only when it serializes the
 * response, so this lets translators skip building elements that would be discarded.
 * <p>
 * Answers are conservative: anything not certain to be dropped is reported as requested. In
 * particular, {@code id} and {@code meta} are always requested, and when the narrative is requested
 * every element is, because the narrative generator reads them while the response is serialized.
 */
public final class ElementSelection {
	
	/** Every element of every resource type is requested. */
	public static final ElementSelection ALL = new ElementSelection((resourceType, elementName) -> true);
	
	private static final String ANY = "*";
	
	/**
	 * Requested element names that require every element: {@code *} and {@code (mandatory)} as
	 * described on {@link #elements(String, Collection)}, and {@code text} because the narrative is
	 * generated from the data elements while the response is serialized.
	 */
	private static final Set<String> EVERY_ELEMENT = new HashSet<>(Arrays.asList(ANY, "(mandatory)", "text"));
	
	private final BiPredicate<String, String> requested;
	
	private ElementSelection(BiPredicate<String, String> requested) {
		this.requested = requested;
	}
	
	/**
	 * @param resourceType the FHIR resource type, e.g. {@code "Patient"}
	 * @param elementName the name of a top-level element of that type, e.g. {@code "telecom"}
	 * @return {@code false} only if the response is certain not to include that element
	 */
	public boolean isRequested(String resourceType, String elementName) {
		return isAlwaysRequested(elementName) || requested.test(resourceType, elementName);
	}
	
	/**
	 * Builds the selection HAPI will apply to a response. The arguments are expected to be what HAPI
	 * itself extracts from the request, i.e. {@code RestfulServerUtils.determineSummaryMode()} and
	 * {@code ElementsParameter.getElementsValueOrNull(request, false)}, so that this agrees with
	 * {@code RestfulServerUtils.configureResponseParser()}.
	 *
	 * @param fhirContext the context whose resource definitions the response is encoded with
	 * @param resourceName the resource type of the request, or {@code null} when it has none (e.g. a
	 *            paging request), in which case unqualified {@code _elements} apply to every type
	 * @param summaryMode the requested {@code _summary} modes
	 * @param elements the {@code _elements} values, or {@code null} if there were none
	 */
	@Nonnull
	public static ElementSelection fromRequest(@Nonnull FhirContext fhirContext, String resourceName,
	        @Nonnull Set<SummaryEnum> summaryMode, Collection<String> elements) {
		if (elements != null && !elements.isEmpty()) {
			// HAPI rejects _elements combined with any _summary other than false; leave that to HAPI
			return summaryMode.stream().allMatch(SummaryEnum.FALSE::equals) ? elements(resourceName, elements) : ALL;
		}
		
		return summaryMode.contains(SummaryEnum.TRUE) ? summary(fhirContext) : ALL;
	}
	
	/**
	 * The elements HAPI encodes with {@code _summary=true}: those its resource definitions flag as
	 * summary elements. The narrative is not encoded in summary mode, so it does not force the rest.
	 */
	@Nonnull
	public static ElementSelection summary(@Nonnull FhirContext fhirContext) {
		return new ElementSelection((resourceType, elementName) -> {
			RuntimeResourceDefinition definition = fhirContext.getResourceDefinition(resourceType);
			for (BaseRuntimeChildDefinition child : definition.getChildrenAndExtension()) {
				if (elementName.equals(child.getElementName())) {
					return child.isSummary();
				}
			}
			
			return true;
		});
	}
	
	/**
	 * The elements HAPI encodes for {@code _elements}. As in HAPI, values starting with an upper-case
	 * letter are qualified by resource type ({@code Patient.name}, or a bare {@code Patient} for the
	 * whole resource); others, including those starting with {@code *}, apply to {@code resourceName},
	 * or to every type when that is blank. Only the first element of a path matters here:
	 * {@code name.family} still needs {@code name} built. A resource type the values do not mention is
	 * left whole.
	 * <p>
	 * A first element of {@code *} or {@code (mandatory)} requests every element. HAPI encodes every
	 * top-level element for a {@code *} path, at least as a shell carrying its id, and building only
	 * the elements with a minimum cardinality above zero for {@code (mandatory)} is not worth the extra
	 * rule.
	 */
	@Nonnull
	public static ElementSelection elements(String resourceName, @Nonnull Collection<String> values) {
		String unqualifiedType = StringUtils.isBlank(resourceName) ? ANY : resourceName;
		Map<String, Set<String>> requested = new HashMap<>();
		
		for (String value : values) {
			if (StringUtils.isBlank(value)) {
				continue;
			}
			
			String[] path = value.trim().split("\\.");
			boolean qualified = Character.isUpperCase(path[0].charAt(0));
			String resourceType = qualified ? path[0] : unqualifiedType;
			int elementIndex = qualified ? 1 : 0;
			String elementName = path.length > elementIndex ? path[elementIndex] : ANY;
			
			requested.computeIfAbsent(resourceType, k -> new HashSet<>())
			        .add(EVERY_ELEMENT.contains(elementName) ? ANY : elementName);
		}
		
		return new ElementSelection((resourceType, elementName) -> {
			Set<String> forType = requested.get(resourceType);
			Set<String> forAll = requested.get(ANY);
			if (forType == null && forAll == null) {
				return true;
			}
			
			return matches(forType, elementName) || matches(forAll, elementName);
		});
	}
	
	/**
	 * This selection widened by the top-level elements that resolving the given {@code _include}s reads
	 * from the resources they start from, e.g. {@code subject} of an Observation for
	 * {@code Observation:patient}. Includes are resolved from translated resources, so those elements
	 * must be built even when the response will not contain them.
	 * <p>
	 * The element is taken from the path of HAPI's R4 definition of the search parameter. Where that
	 * cannot be resolved to a single element, every element of the include's resource type is
	 * requested.
	 */
	@Nonnull
	public ElementSelection withElementsReadBy(@Nonnull Collection<Include> includes) {
		Map<String, Set<String>> read = new HashMap<>();
		for (Include include : includes) {
			String resourceType = include.getParamType();
			if (resourceType == null) {
				return ALL;
			}
			
			read.computeIfAbsent(resourceType, k -> new HashSet<>())
			        .add(elementReadBy(resourceType, include.getParamName()));
		}
		
		return new ElementSelection((resourceType, elementName) -> requested.test(resourceType, elementName)
		        || matches(read.get(resourceType), elementName));
	}
	
	/**
	 * The top-level element every alternative of the search parameter's R4 path starts with, or
	 * {@link #ANY} if there is none or they differ. Handles paths such as {@code Observation.subject},
	 * {@code Encounter.subject.where(resolve() is Patient)} and
	 * {@code (MedicationRequest.medication as Reference)}.
	 */
	private static String elementReadBy(String resourceType, String paramName) {
		RuntimeResourceDefinition definition;
		try {
			definition = FhirContext.forR4Cached().getResourceDefinition(resourceType);
		}
		catch (DataFormatException e) {
			return ANY;
		}
		
		RuntimeSearchParam searchParam = paramName == null ? null : definition.getSearchParam(paramName);
		if (searchParam == null || StringUtils.isBlank(searchParam.getPath())) {
			return ANY;
		}
		
		Pattern elementOfType = Pattern.compile("^\\(?" + Pattern.quote(resourceType) + "\\.([A-Za-z][A-Za-z0-9]*)");
		String element = null;
		for (String path : searchParam.getPathsSplit()) {
			Matcher matcher = elementOfType.matcher(path.trim());
			if (!matcher.find()) {
				continue;
			}
			
			if (element != null && !element.equals(matcher.group(1))) {
				return ANY;
			}
			
			element = matcher.group(1);
		}
		
		return element == null ? ANY : element;
	}
	
	/**
	 * Mirrors HAPI's {@code EncodeContextPathElement.matches()}, under which a requested name also
	 * matches an element whose name it extends with an upper-case letter. That is how
	 * {@code valueQuantity} selects {@code value}, but it equally makes {@code classHistory} select
	 * {@code class}.
	 */
	private static boolean matches(Set<String> requestedNames, String elementName) {
		if (requestedNames == null) {
			return false;
		}
		
		for (String requestedName : requestedNames) {
			if (ANY.equals(requestedName) || requestedName.equals(elementName)
			        || (requestedName.length() > elementName.length() && requestedName.startsWith(elementName)
			                && Character.isUpperCase(requestedName.charAt(elementName.length())))) {
				return true;
			}
		}
		
		return false;
	}
	
	private static boolean isAlwaysRequested(String elementName) {
		return "id".equals(elementName) || "meta".equals(elementName);
	}
}
