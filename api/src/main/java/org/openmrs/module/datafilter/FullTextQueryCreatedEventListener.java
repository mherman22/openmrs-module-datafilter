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

import static org.openmrs.module.datafilter.DataFilterConstants.MODULE_ID;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.search.engine.search.predicate.SearchPredicate;
import org.hibernate.search.engine.search.predicate.dsl.SearchPredicateFactory;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.Daemon;
import org.openmrs.api.db.hibernate.search.SearchAndEntityCollection;
import org.openmrs.api.db.hibernate.search.SearchCreatedEvent;
import org.openmrs.api.db.hibernate.search.SearchQueryContributor;
import org.openmrs.module.datafilter.registration.FilterParameter;
import org.openmrs.module.datafilter.registration.FullTextFilterRegistration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * Automatic Full-Text Search Filter Interceptor for Hibernate Search 6.x.
 * <p>
 * This event listener provides <strong>transparent, automatic</strong> data filtering for all
 * full-text search queries in OpenMRS 2.8.0+. It intercepts search query creation events and
 * injects row-level security filters based on entity-basis mappings without requiring any changes
 * to OpenMRS core search code.
 * <p>
 * <strong>Architecture Overview:</strong>
 * <ol>
 * <li>OpenMRS core creates a full-text search via
 * {@link org.hibernate.search.mapper.orm.session.SearchSession#search(Collection)}</li>
 * <li>{@link org.openmrs.api.db.hibernate.search.session.EventPublisherDelegatingSearchSession}
 * wraps the search and publishes {@link SearchCreatedEvent}</li>
 * <li>This listener intercepts the event and examines the entity classes being searched</li>
 * <li>For each enabled filter, calls {@link DataFilterListener#onEnableFilter(DataFilterContext)}
 * to determine accessible data (e.g., user's assigned locations)</li>
 * <li>Constructs {@link SearchPredicate} objects using the filter implementation classes (e.g.,
 * {@link org.openmrs.module.datafilter.impl.PatientIdFullTextFilter})</li>
 * <li>Injects combined predicates into the query via
 * {@link org.openmrs.api.db.hibernate.search.SearchQueryContributor#setFinalPredicate(Function)}</li>
 * <li>Search executes with filters automatically applied - users only see authorized records</li>
 * </ol>
 * <p>
 * <strong>Migration from Hibernate Search 5.x:</strong><br>
 * This class replaces the HS 5.x event listener that used {@code FullTextQueryCreatedEvent} (now
 * removed) and {@code query.enableFullTextFilter()}. The new implementation uses OpenMRS 2.8.0's
 * {@link SearchCreatedEvent} with predicate-based filtering via {@link SearchQueryContributor}.
 * <p>
 * <strong>Security Model:</strong>
 * <ul>
 * <li>Filtering is skipped for daemon threads (system processes need unrestricted access)</li>
 * <li>Filters can be disabled per-user via bypass privileges (e.g., "filterName_ByPass")</li>
 * <li>Filters can be disabled globally via properties (e.g., "filterName.disabled")</li>
 * <li>Super users are handled by {@link DataFilterListener} implementations</li>
 * <li>Empty access results in no records returned (security fail-safe)</li>
 * </ul>
 * <p>
 * <strong>Filter Configuration:</strong><br>
 * Filters are defined in JSON files (e.g., {@code filters/fulltext/location.json}) and loaded at
 * module startup. Each filter specifies target entity classes, implementation class, and
 * parameters.
 * <p>
 * <strong>Example:</strong> Location-based filtering ensures users only see patient records (and
 * related data like PersonName, PatientIdentifier) for patients associated with locations the user
 * has been granted access to via the {@code datafilter_entity_basis_map} table.
 *
 * @see SearchCreatedEvent
 * @see org.openmrs.api.db.hibernate.search.SearchQueryContributor
 * @see org.openmrs.module.datafilter.impl.PatientIdFullTextFilter
 * @see DataFilterListener
 * @since 3.0.0 (updated for OpenMRS 2.8.0 and Hibernate Search 6.x)
 */
@Component(MODULE_ID + "FullTextQueryCreatedEventListener")
public class FullTextQueryCreatedEventListener implements ApplicationListener<SearchCreatedEvent> {
	
	private static final Logger log = LoggerFactory.getLogger(FullTextQueryCreatedEventListener.class);
	
	/**
	 * @see ApplicationListener#onApplicationEvent(ApplicationEvent)
	 */
	@Override
	public void onApplicationEvent(SearchCreatedEvent event) {
		if (Daemon.isDaemonThread()) {
			if (log.isTraceEnabled()) {
				log.trace("Skipping enabling of full text filters on daemon thread");
			}
			
			return;
		}
		
		SearchAndEntityCollection<?> queryAndEntityCollection = (SearchAndEntityCollection<?>) event.getSource();
		Collection<?> entityCollection = queryAndEntityCollection.getEntityCollection();
		
		Class<?> entityClass = null;
		if (entityCollection != null && !entityCollection.isEmpty()) {
			entityClass = (Class<?>) entityCollection.iterator().next();
		}
		
		if (entityClass == null) {
			if (log.isDebugEnabled()) {
				log.debug("No entity class found in search event, skipping filtering");
			}
			return;
		}
		
		Set<String> enabledFilters = new HashSet<>();
		Set<Class> filteredClasses = new HashSet<>();
		for (FullTextFilterRegistration registration : Util.getFullTextFilterRegistrations()) {
			filteredClasses.addAll(registration.getTargetClasses());
			if (!Util.skipFilter(registration.getName())) {
				enabledFilters.add(registration.getName());
			}
		}
		
		if (!filteredClasses.contains(entityClass)) {
			if (log.isDebugEnabled()) {
				log.debug("Skipping enabling of filters on the full text query for " + entityClass.getName());
			}
			
			return;
		}
		
		if (log.isDebugEnabled()) {
			log.debug("Enabling filters on the full text query for " + entityClass.getName());
		}
		
		final Class<?> finalEntityClass = entityClass;
		final Map<String, Map<String, Object>> filterParamsMap = new HashMap<>();
		final List<FullTextFilterRegistration> filtersToApply = new ArrayList<>();
		
		filterLoop: for (FullTextFilterRegistration registration : Util.getFullTextFilterRegistrations()) {
			if (!enabledFilters.contains(registration.getName())) {
				continue;
			}
			
			if (CollectionUtils.isNotEmpty(registration.getParameters())) {
				filterParamsMap.put(registration.getName(), new HashMap<>());
			}
			
			DataFilterContext filterContext = new FullTextDataFilterContext(registration.getName(), filterParamsMap,
			        finalEntityClass);
			
			List<DataFilterListener> listeners = Context.getRegisteredComponents(DataFilterListener.class);
			
			for (DataFilterListener listener : listeners) {
				if (listener.supports(registration.getName())) {
					boolean enable = listener.onEnableFilter(filterContext);
					if (!enable) {
						enabledFilters.remove(registration.getName());
						continue filterLoop;
					}
					
					break;
				}
			}
			
			filtersToApply.add(registration);
		}
		
		if (!filtersToApply.isEmpty()) {
			Function<SearchPredicateFactory, SearchPredicate> existingPredicate = queryAndEntityCollection
			        .getFinalPredicate();
			queryAndEntityCollection.setFinalPredicate(predicateFactory -> {
				List<SearchPredicate> filterPredicates = new ArrayList<>();
				
				for (FullTextFilterRegistration registration : filtersToApply) {
					SearchPredicate predicate = createPredicateForFilter(registration,
					    filterParamsMap.get(registration.getName()), predicateFactory);
					
					if (predicate != null) {
						filterPredicates.add(predicate);
					}
				}
				
				if (filterPredicates.isEmpty()) {
					return existingPredicate != null ? existingPredicate.apply(predicateFactory) : null;
				}
				
				SearchPredicate combinedFilters;
				if (filterPredicates.size() == 1) {
					combinedFilters = filterPredicates.get(0);
				} else {
					SearchPredicate first = filterPredicates.get(0);
					SearchPredicate[] rest = filterPredicates.subList(1, filterPredicates.size())
					        .toArray(new SearchPredicate[0]);
					combinedFilters = predicateFactory.and(first, rest).toPredicate();
				}
				
				if (existingPredicate != null) {
					SearchPredicate existing = existingPredicate.apply(predicateFactory);
					return predicateFactory.and(existing, combinedFilters).toPredicate();
				} else {
					return combinedFilters;
				}
			});
		}
	}
	
	/**
	 * Creates a predicate for a specific filter by instantiating the filter implementation, setting
	 * parameters, and calling its getPredicate() method.
	 *
	 * @param registration The filter registration configuration
	 * @param parameters The parameter values to set on the filter
	 * @param predicateFactory The SearchPredicateFactory for creating predicates
	 * @return A SearchPredicate for this filter, or null if creation fails
	 */
	private SearchPredicate createPredicateForFilter(FullTextFilterRegistration registration, Map<String, Object> parameters,
	        SearchPredicateFactory predicateFactory) {
		
		try {
			Object filterImpl = registration.getImplClass().getDeclaredConstructor().newInstance();
			if (parameters != null) {
				for (FilterParameter param : registration.getParameters()) {
					String paramName = param.getName();
					Object paramValue = parameters.get(paramName);
					
					if (paramValue == null) {
						log.warn("Parameter value is null for: {} in filter: {}", paramName, registration.getName());
						continue;
					}
					
					String setterName = "set" + StringUtils.capitalize(paramName);
					
					Method setter = null;
					for (Method method : registration.getImplClass().getMethods()) {
						if (method.getName().equals(setterName) && method.getParameterCount() == 1) {
							Class<?> paramType = method.getParameterTypes()[0];
							if (paramType.isAssignableFrom(paramValue.getClass())) {
								setter = method;
								break;
							}
						}
					}
					
					if (setter != null) {
						setter.invoke(filterImpl, paramValue);
					} else {
						log.warn("Setter method not found: {} for filter: {}", setterName, registration.getName());
					}
				}
			}
			
			Method getPredicateMethod = registration.getImplClass().getMethod("getPredicate", SearchPredicateFactory.class);
			return (SearchPredicate) getPredicateMethod.invoke(filterImpl, predicateFactory);
			
		}
		catch (Exception e) {
			log.error("Error creating predicate for filter: {}", registration.getName(), e);
			return null;
		}
	}
	
}
