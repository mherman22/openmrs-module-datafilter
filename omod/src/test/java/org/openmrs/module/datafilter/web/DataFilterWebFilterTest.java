/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.datafilter.web;

import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mockStatic;

import javax.servlet.FilterChain;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;
import org.openmrs.module.datafilter.DataFilterSessionContext;

public class DataFilterWebFilterTest {
	
	@Mock
	private FilterChain filterChain;
	
	private MockedStatic<DataFilterSessionContext> mockedContext;
	
	private AutoCloseable mocks;
	
	@Before
	public void setUp() {
		mocks = MockitoAnnotations.openMocks(this);
		mockedContext = mockStatic(DataFilterSessionContext.class);
	}
	
	@After
	public void tearDown() throws Exception {
		if (mockedContext != null) {
			mockedContext.close();
		}
		if (mocks != null) {
			mocks.close();
		}
	}
	
	@Test
	public void doFilter_shouldAlwaysResetTheFiltersOnTheCurrentThread() throws Exception {
		AtomicBoolean wasCalled = new AtomicBoolean(false);
		mockedContext.when(DataFilterSessionContext::reset).thenAnswer((invocation) -> {
			wasCalled.set(true);
			return null;
		});
		
		new DataFilterWebFilter().doFilter(null, null, filterChain);
		
		assertTrue(wasCalled.get());
	}
	
}
