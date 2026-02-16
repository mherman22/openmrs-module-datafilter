/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.datafilter.filter;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;
import org.openmrs.api.context.Context;
import org.openmrs.module.datafilter.web.UserFormSubmissionHandler;
import org.openmrs.web.WebConstants;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.FilterChain;

import java.io.IOException;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;

public class SubmissionFilterTest {
	
	@Mock
	private FilterChain filterChain;
	
	private MockHttpServletRequest httpServletRequest;
	
	private MockHttpServletResponse httpServletResponse;
	
	@Mock
	private UserFormSubmissionHandler handler;
	
	private SubmissionFilter submissionFilter;
	
	private AutoCloseable mocks;
	
	@Before
	public void setUp() throws Exception {
		mocks = MockitoAnnotations.openMocks(this);
		httpServletRequest = new MockHttpServletRequest();
		httpServletResponse = new MockHttpServletResponse();
		submissionFilter = new SubmissionFilter();
	}
	
	@After
	public void tearDown() throws Exception {
		if (mocks != null) {
			mocks.close();
		}
	}
	
	@Test
	public void doFilterToThrowExceptionWhenErrorOnHandleRequest() throws Exception {
		try (MockedStatic<Context> mockedContext = mockStatic(Context.class)) {
			mockedContext
			        .when(() -> Context.getRegisteredComponent("userFormSubmissionHandler", UserFormSubmissionHandler.class))
			        .thenReturn(handler);
			
			doThrow(new IOException()).when(handler).handle(httpServletRequest, httpServletResponse, filterChain);
			
			submissionFilter.doFilter(httpServletRequest, httpServletResponse, filterChain);
			Assert.assertEquals("Error while processing user form",
			    httpServletRequest.getSession().getAttribute(WebConstants.OPENMRS_ERROR_ATTR));
		}
	}
	
	@Test
	public void doFilterToThrowExceptionWhenRegisteredComponentIsNotPresent() {
		try (MockedStatic<Context> mockedContext = mockStatic(Context.class)) {
			submissionFilter.doFilter(httpServletRequest, httpServletResponse, filterChain);
			Assert.assertEquals("Error while processing user form",
			    httpServletRequest.getSession().getAttribute(WebConstants.OPENMRS_ERROR_ATTR));
		}
	}
}
