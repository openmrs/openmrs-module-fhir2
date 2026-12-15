/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.providers;

import static org.mockito.Mockito.when;
import static org.springframework.http.HttpHeaders.ACCEPT;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;

import javax.annotation.Nonnull;
import javax.servlet.ServletConfig;
import javax.servlet.ServletException;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.MalformedURLException;
import java.net.URL;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import ca.uhn.fhir.rest.api.RequestTypeEnum;
import ca.uhn.fhir.rest.server.IResourceProvider;
import ca.uhn.fhir.rest.server.interceptor.LoggingInterceptor;
import lombok.SneakyThrows;
import org.hamcrest.Description;
import org.hamcrest.Matcher;
import org.hamcrest.TypeSafeMatcher;
import org.hl7.fhir.instance.model.api.IBaseBundle;
import org.hl7.fhir.instance.model.api.IBaseOperationOutcome;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.junit.After;
import org.junit.Before;
import org.mockito.Mock;
import org.openmrs.User;
import org.openmrs.api.APIException;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.UserContext;
import org.openmrs.api.db.ContextDAO;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.impl.FhirGlobalPropertyServiceImpl;
import org.openmrs.module.fhir2.api.util.FhirRequestContext;
import org.openmrs.module.fhir2.web.servlet.FhirRestServlet;
import org.openmrs.module.fhir2.web.util.FhirRequestContextInterceptor;
import org.springframework.context.support.ReloadableResourceBundleMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.mock.web.MockServletContext;

public abstract class BaseFhirResourceProviderWebTest<T extends IResourceProvider, U extends IBaseResource> {
	
	private ServletConfig servletConfig;
	
	private IParser parser;
	
	private LoggingInterceptor interceptor;
	
	private FhirRequestContextInterceptor fhirRequestContextInterceptor;
	
	private FhirRestServlet servlet;
	
	@Mock
	private ContextDAO contextDAO;
	
	@Mock
	private UserContext userContext;
	
	@Mock
	private User user;
	
	// This must be implemented by subclasses
	public abstract T getResourceProvider();
	
	@Before
	public void setup() throws ServletException {
		when(userContext.getAuthenticatedUser()).thenReturn(user);
		
		Context.setDAO(contextDAO);
		Context.openSession();
		Context.setUserContext(userContext);
		
		parser = getFhirContext().newJsonParser();
		
		interceptor = new LoggingInterceptor();
		interceptor.setLoggerName("org.openmrs.module.fhir2.accessLog");
		
		fhirRequestContextInterceptor = new FhirRequestContextInterceptor();
		fhirRequestContextInterceptor.setFhirRequestContext(new FhirRequestContext());
		
		MockServletContext servletContext = new MockServletContext();
		servletConfig = new MockServletConfig(servletContext, getServletName());
		
		setupFhirServlet();
	}
	
	@After
	public void tearDown() {
		Context.closeSession();
	}
	
	// These are expected to be implemented by version-specific sub-classes
	public abstract String getServletName();
	
	public abstract FhirContext getFhirContext();
	
	public abstract FhirRestServlet getRestfulServer();
	
	public abstract void describeOperationOutcome(Description mismatchDescription, IBaseOperationOutcome operationOutcome);
	
	public abstract Class<? extends IBaseOperationOutcome> getOperationOutcomeClass();
	
	public void setupFhirServlet() throws ServletException {
		servlet = getRestfulServer();
		servlet.setFhirContext(getFhirContext());
		servlet.setLoggingInterceptor(interceptor);
		servlet.setFhirRequestContextInterceptor(fhirRequestContextInterceptor);
		servlet.setGlobalPropertyService(new FhirGlobalPropertyServiceImpl() {
			
			@Override
			public String getGlobalProperty(String property, String defaultValue) {
				return defaultValue;
			}
			
			@Override
			public int getGlobalPropertyAsInteger(String property, int defaultValue) throws APIException {
				switch (property) {
					case FhirConstants.OPENMRS_FHIR_DEFAULT_PAGE_SIZE:
						return 10;
					case FhirConstants.OPENMRS_FHIR_MAXIMUM_PAGE_SIZE:
						return 100;
				}
				return -1;
			}
		});
		
		servlet.setResourceProviders(getResourceProvider());
		ReloadableResourceBundleMessageSource messageSource = new ReloadableResourceBundleMessageSource();
		messageSource.setBasename("classpath:messages");
		servlet.setMessageSource(messageSource);
		servlet.init(servletConfig);
	}
	
	public Matcher<MockHttpServletResponse> isOk() {
		return new IsOkMatcher();
	}
	
	public Matcher<MockHttpServletResponse> isNotFound() {
		return statusEquals(HttpStatus.NOT_FOUND);
	}
	
	public Matcher<MockHttpServletResponse> isCreated() {
		return statusEquals(HttpStatus.CREATED);
	}
	
	public Matcher<MockHttpServletResponse> isBadRequest() {
		return statusEquals(HttpStatus.BAD_REQUEST);
	}
	
	public Matcher<MockHttpServletResponse> isMethodNotAllowed() {
		return statusEquals(HttpStatus.METHOD_NOT_ALLOWED);
	}
	
	public Matcher<MockHttpServletResponse> statusEquals(final int status) {
		return new StatusEqualsMatcher(status);
	}
	
	public Matcher<MockHttpServletResponse> statusEquals(HttpStatus status) {
		return statusEquals(status.value());
	}
	
	public FhirRequestBuilder get(@Nonnull String uri) throws MalformedURLException {
		return new FhirRequestBuilder(RequestTypeEnum.GET, "http://localhost:8080/" + getServletName() + uri);
	}
	
	public FhirRequestBuilder post(@Nonnull String uri) throws MalformedURLException {
		return new FhirRequestBuilder(RequestTypeEnum.POST, "http://localhost:8080/" + getServletName() + uri);
	}
	
	public FhirRequestBuilder put(@Nonnull String uri) throws MalformedURLException {
		return new FhirRequestBuilder(RequestTypeEnum.PUT, "http://localhost:8080/" + getServletName() + uri);
	}
	
	public FhirRequestBuilder delete(@Nonnull String uri) throws MalformedURLException {
		return new FhirRequestBuilder(RequestTypeEnum.DELETE, "http://localhost:8080/" + getServletName() + uri);
	}
	
	@SuppressWarnings("unchecked")
	public U readResponse(MockHttpServletResponse response) throws UnsupportedEncodingException {
		return (U) parser.parseResource(response.getContentAsString());
	}
	
	public IBaseBundle readBundleResponse(MockHttpServletResponse response) throws UnsupportedEncodingException {
		return (IBaseBundle) parser.parseResource(response.getContentAsString());
	}
	
	public IBaseOperationOutcome readOperationOutcome(MockHttpServletResponse response) throws UnsupportedEncodingException {
		return parser.parseResource(getOperationOutcomeClass(), response.getContentAsString());
	}
	
	public static class FhirMediaTypes {
		
		public static final MediaType JSON;
		
		public static final MediaType XML;
		
		static {
			JSON = MediaType.valueOf("application/fhir+json");
			XML = MediaType.valueOf("application/fhir+xml");
		}
		
		private FhirMediaTypes() {
		}
	}
	
	private abstract class HttpResponseMatcher extends TypeSafeMatcher<MockHttpServletResponse> {
		
		@SneakyThrows
		@Override
		protected void describeMismatchSafely(MockHttpServletResponse item, Description mismatchDescription) {
			IBaseOperationOutcome operationOutcome = readOperationOutcome(item);
			
			mismatchDescription.appendText("response with status code ").appendValue(item.getStatus());
			
			if (operationOutcome != null) {
				describeOperationOutcome(mismatchDescription, operationOutcome);
			}
		}
	}
	
	private class IsOkMatcher extends HttpResponseMatcher {
		
		@Override
		protected boolean matchesSafely(MockHttpServletResponse item) {
			int status = item.getStatus();
			return status >= HttpStatus.OK.value() && status < HttpStatus.BAD_REQUEST.value();
		}
		
		@Override
		public void describeTo(Description description) {
			description.appendText("response with HTTP status indicating request was handled successfully");
		}
	}
	
	private class StatusEqualsMatcher extends HttpResponseMatcher {
		
		private final int status;
		
		private StatusEqualsMatcher(int status) {
			this.status = status;
		}
		
		@Override
		protected boolean matchesSafely(MockHttpServletResponse item) {
			return item.getStatus() == status;
		}
		
		@Override
		public void describeTo(Description description) {
			description.appendText("response with HTTP status ").appendValue(status);
		}
	}
	
	public class FhirRequestBuilder {
		
		private final MockHttpServletRequest request;
		
		private FhirRequestBuilder(RequestTypeEnum requestType, String uri) throws MalformedURLException {
			request = new MockHttpServletRequest();
			request.setMethod(requestType.toString());
			URL url = new URL(uri);
			request.setRequestURI(url.getPath());
			request.setQueryString(url.getQuery());
		}
		
		public FhirRequestBuilder accept(@Nonnull MediaType mediaType) {
			request.addHeader(ACCEPT, mediaType.toString());
			return this;
		}
		
		public FhirRequestBuilder jsonContent(@Nonnull String json) {
			request.addHeader(CONTENT_TYPE, FhirMediaTypes.JSON.toString());
			request.setContent(json.getBytes());
			return this;
		}
		
		public MockHttpServletResponse go() throws ServletException, IOException {
			MockHttpServletResponse response = new MockHttpServletResponse();
			servlet.service(request, response);
			return response;
		}
	}
}
