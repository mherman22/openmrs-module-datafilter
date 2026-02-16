/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.datafilter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.After;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;
import org.openmrs.module.datafilter.registration.HibernateFilterRegistration;
import org.openmrs.util.OpenmrsClassLoader;
import org.slf4j.Logger;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

public class DataFilterSessionFactoryBeanTest {
	
	@Mock
	private Logger mockLogger;
	
	@Mock
	private OpenmrsClassLoader mockClassLoader;
	
	private DataFilterSessionFactoryBean sessionFactoryBean;
	
	private static class Module1Entity {}
	
	private static class UnfilteredModule1Entity {}
	
	private static class Module2Entity {}
	
	private AutoCloseable mocksClosable = null;
	
	private MockedStatic<Util> utilMock = null;
	
	private MockedStatic<OpenmrsClassLoader> classLoaderMock = null;
	
	@Before
	public void setup() throws Exception {
		sessionFactoryBean = new DataFilterSessionFactoryBean();
		
		mocksClosable = MockitoAnnotations.openMocks(this);
		utilMock = Mockito.mockStatic(Util.class);
		classLoaderMock = Mockito.mockStatic(OpenmrsClassLoader.class);
		setStaticField(DataFilterSessionFactoryBean.class, Logger.class, mockLogger);
	}
	
	@After
	public void tearDown() throws Exception {
		if (mocksClosable != null) {
			mocksClosable.close();
		}
		if (utilMock != null) {
			utilMock.close();
		}
		if (classLoaderMock != null) {
			classLoaderMock.close();
		}
	}
	
	/**
	 * Helper method to set a static field using reflection
	 */
	private void setStaticField(Class<?> clazz, Class<?> fieldType, Object value) throws Exception {
		Field field = null;
		for (Field f : clazz.getDeclaredFields()) {
			if (fieldType.isAssignableFrom(f.getType())) {
				field = f;
				break;
			}
		}
		if (field != null) {
			field.setAccessible(true);
			field.set(null, value);
		}
	}
	
	/**
	 * Helper method to get a field value using reflection
	 */
	private Object getField(Object obj, String fieldName) throws Exception {
		Field field = obj.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(obj);
	}
	
	/**
	 * Helper method to set a field value using reflection
	 */
	private void setField(Object obj, String fieldName, Object value) throws Exception {
		Field field = obj.getClass().getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(obj, value);
	}
	
	@Test
	@Ignore("Mockito cannot mock OpenmrsClassLoader - causes infinite loops")
	public void setMappingResources_shouldDoNothingIfNoModuleFilterRegistrationsAreFound() {
		when(mockLogger.isDebugEnabled()).thenReturn(true);
		utilMock.when(Util::getClassFiltersMap).thenReturn(Collections.emptyMap());
		
		sessionFactoryBean.setMappingResources();
		
		verify(mockLogger, times(1)).debug("No registered filters found for hbm files");
	}
	
	@Test
	@Ignore("Mockito cannot mock OpenmrsClassLoader - causes infinite loops")
	public void setMappingResources_shouldRegisterModuleFilters() throws Exception {
		final String module1EntityHbmFile = "Module1Entity.hbm.xml";
		final String module1UnFilteredEntityHbmFile = "Module1UnFilteredEntity.hbm.xml";
		final String module2EntityHbmFile = "Module2Entity.hbm.xml";
		final String filteredResourcesLocation = "/some/path";
		final Set<String> mappingResources = Stream
		        .of(module1EntityHbmFile, module1UnFilteredEntityHbmFile, module2EntityHbmFile).collect(Collectors.toSet());
		setField(sessionFactoryBean, "mappingResources", mappingResources);
		Map<Class<?>, List<HibernateFilterRegistration>> classFiltersMap = new HashMap<>();
		List<HibernateFilterRegistration> module1EntityFilters = Collections
		        .singletonList(mock(HibernateFilterRegistration.class));
		List<HibernateFilterRegistration> module2EntityFilters = Collections
		        .singletonList(mock(HibernateFilterRegistration.class));
		classFiltersMap.put(Module1Entity.class, module1EntityFilters);
		classFiltersMap.put(Module2Entity.class, module2EntityFilters);
		utilMock.when(Util::getClassFiltersMap).thenReturn(classFiltersMap);
		sessionFactoryBean.setFilteredResourcesLocation(filteredResourcesLocation);
		utilMock.when(() -> Util.getMappedClassName(module1EntityHbmFile)).thenReturn(Module1Entity.class.getName());
		utilMock.when(() -> Util.getMappedClassName(module1UnFilteredEntityHbmFile))
		        .thenReturn(UnfilteredModule1Entity.class.getName());
		utilMock.when(() -> Util.getMappedClassName(module2EntityHbmFile)).thenReturn(Module2Entity.class.getName());
		classLoaderMock.when(OpenmrsClassLoader::getInstance).thenReturn(mockClassLoader);
		when(mockClassLoader.loadClass(Module1Entity.class.getName())).thenReturn((Class) Module1Entity.class);
		when(mockClassLoader.loadClass(UnfilteredModule1Entity.class.getName()))
		        .thenReturn((Class) UnfilteredModule1Entity.class);
		when(mockClassLoader.loadClass(Module2Entity.class.getName())).thenReturn((Class) Module2Entity.class);
		String expectedModule1ResourcePath = filteredResourcesLocation + "/" + module1EntityHbmFile;
		File newModule1EntityHbmFile = mock(File.class);
		when(newModule1EntityHbmFile.getAbsolutePath()).thenReturn(expectedModule1ResourcePath);
		String expectedModule2ResourcePath = filteredResourcesLocation + "/" + module2EntityHbmFile;
		File newModule2EntityHbmFile = mock(File.class);
		when(newModule2EntityHbmFile.getAbsolutePath()).thenReturn(expectedModule2ResourcePath);
		utilMock.when(() -> Util.createNewMappingFile(eq(module1EntityHbmFile), eq(module1EntityFilters), any(File.class)))
		        .thenReturn(newModule1EntityHbmFile);
		utilMock.when(() -> Util.createNewMappingFile(eq(module2EntityHbmFile), anyList(), any(File.class)))
		        .thenReturn(newModule2EntityHbmFile);
		
		sessionFactoryBean.setMappingResources(mappingResources.toArray(new String[] {}));
		
		Resource[] mappingLocations = (Resource[]) getField(sessionFactoryBean, "mappingLocations");
		assertEquals(2, mappingLocations.length);
		assertNotNull(Stream.of(mappingLocations)
		        .filter(r -> ((FileSystemResource) r).getPath().equals(expectedModule1ResourcePath)).findFirst().get());
		assertNotNull(Stream.of(mappingLocations)
		        .filter(r -> ((FileSystemResource) r).getPath().equals(expectedModule2ResourcePath)).findFirst().get());
		assertEquals(1, mappingResources.size());
		assertEquals(module1UnFilteredEntityHbmFile, mappingResources.iterator().next());
	}
	
}
