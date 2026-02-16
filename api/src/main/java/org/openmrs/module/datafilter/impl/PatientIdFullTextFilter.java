/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.datafilter.impl;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.util.BytesRef;
import org.hibernate.search.engine.search.predicate.SearchPredicate;
import org.hibernate.search.engine.search.predicate.dsl.SearchPredicateFactory;

/**
 * Patient ID-Based Full-Text Search Filter for Hibernate Search 6.x.
 * <p>
 * This filter implementation enforces row-level security for patient clinical data in full-text
 * searches by restricting results to only include records associated with specific patient IDs. It
 * is the core filtering mechanism for location-based access control in the datafilter module.
 * <p>
 * <strong>Security Model:</strong>
 * <ul>
 * <li><strong>Entity-Basis Mapping:</strong> Users are assigned to locations via
 * {@code datafilter_entity_basis_map}</li>
 * <li><strong>Patient-Location Link:</strong> Patients are associated with locations via person
 * attributes</li>
 * <li><strong>Access Resolution:</strong> {@link ImplFullTextDataFilterListener} queries accessible
 * patient IDs based on user's location assignments</li>
 * <li><strong>Filter Application:</strong> This class creates predicates that match only those
 * patient IDs</li>
 * </ul>
 * <p>
 * <strong>Applicable Entity Types:</strong><br>
 * Configured to filter searches on:
 * <ul>
 * <li>{@link org.openmrs.PatientIdentifier} - Filtered by {@code patient.personId} field</li>
 * <li>{@link org.openmrs.PersonName} - Filtered by {@code person.personId} field</li>
 * <li>{@link org.openmrs.PersonAttribute} - Filtered by {@code person.personId} field</li>
 * </ul>
 * See {@code filters/fulltext/location.json} for configuration details.
 * <p>
 * <strong>How It Works:</strong> <pre>
 * 1. User assigned to Locations [5, 7] via datafilter_entity_basis_map
 * 2. AccessUtil.getAccessiblePersonIds() queries patients in those locations → [101, 203, 305]
 * 3. ImplFullTextDataFilterListener sets:
 *    - field = "person.personId" (for PersonName searches)
 *    - patientIds = ["101", "203", "305"]
 * 4. This filter creates predicate:
 *    predicateFactory.terms()
 *      .field("person.personId")
 *      .matchingAny(["101", "203", "305"])
 * 5. Search index filtered at query time → only matching documents returned
 * 6. User sees only PersonName records for patients 101, 203, 305
 * </pre>
 * <p>
 * <strong>Migration from Hibernate Search 5.x:</strong>
 * <ul>
 * <li><strong>Old:</strong> {@code @Factory} method returning
 * {@link org.apache.lucene.search.Filter}</li>
 * <li><strong>Old:</strong> Used {@code TermsFilter} and {@code CachingWrapperFilter} (Lucene
 * 5.x)</li>
 * <li><strong>New:</strong> {@link #getPredicate(SearchPredicateFactory)} returns
 * {@link SearchPredicate}</li>
 * <li><strong>New:</strong> Uses {@code predicateFactory.terms()} (Hibernate Search 6.x native
 * API)</li>
 * <li><strong>New:</strong> Alternative {@link #createLuceneQuery()} for direct Lucene 8.x
 * integration</li>
 * </ul>
 * <p>
 * <strong>Performance:</strong>
 * <ul>
 * <li>Filtering occurs at the search index level (before result hydration)</li>
 * <li>Lucene's {@code TermInSetQuery} is optimized for multiple term matching</li>
 * <li>Caching handled automatically by Hibernate Search 6.x (no manual wrapper needed)</li>
 * <li>Security checks occur once per query, not per document</li>
 * </ul>
 * <p>
 * <strong>Security Fail-Safe:</strong><br>
 * If {@code patientIds} is null or empty (user has no location access), the filter returns
 * {@code matchNone()} predicate, ensuring zero results are returned rather than exposing all data.
 *
 * @see ImplFullTextDataFilterListener
 * @see AccessUtil#getAccessiblePersonIds(Class)
 * @see FullTextQueryCreatedEventListener
 * @since 1.0.0 (updated for HS 6.x in 3.0.0)
 */
public class PatientIdFullTextFilter {
	
	private String field;
	
	private Set<String> patientIds;
	
	/**
	 * Sets the Lucene/Hibernate Search field name to filter on.
	 * <p>
	 * This field should contain patient or person IDs in the search index. Typical values:
	 * <ul>
	 * <li>{@code "patient.personId"} - For PatientIdentifier entities</li>
	 * <li>{@code "person.personId"} - For PersonName and PersonAttribute entities</li>
	 * </ul>
	 * The field value is determined by {@link ImplFullTextDataFilterListener} based on the entity class
	 * being searched.
	 *
	 * @param field the indexed field name containing patient/person IDs
	 */
	public void setField(String field) {
		this.field = field;
	}
	
	/**
	 * Sets the collection of patient IDs that the user has access to.
	 * <p>
	 * This set contains the person IDs of all patients the authenticated user is authorized to view,
	 * based on their location assignments in the {@code datafilter_entity_basis_map} table. The IDs are
	 * retrieved by {@link ImplFullTextDataFilterListener} via
	 * {@link AccessUtil#getAccessiblePersonIds(Class)}.
	 * <p>
	 * <strong>Security Note:</strong> If this set is empty or null, the filter will return zero results
	 * (fail-safe behavior). It will NOT return all records.
	 *
	 * @param patientIds the set of accessible patient person IDs (as strings)
	 */
	public void setPatientIds(Set<String> patientIds) {
		this.patientIds = patientIds;
	}
	
	/**
	 * Creates a Hibernate Search 6.x predicate for patient ID filtering.
	 * <p>
	 * This is the primary method called by {@link FullTextQueryCreatedEventListener} to create
	 * filtering predicates. It uses the native Hibernate Search 6.x {@code terms} predicate which is
	 * equivalent to Lucene's IN clause: {@code WHERE field IN (patientIds)}.
	 * <p>
	 * <strong>Behavior:</strong>
	 * <ul>
	 * <li><strong>Normal case:</strong> Returns {@code field IN (patientIds)} predicate</li>
	 * <li><strong>Empty access:</strong> Returns {@code matchNone()} - zero results (security
	 * fail-safe)</li>
	 * </ul>
	 * <p>
	 * <strong>Performance:</strong> The {@code terms()} predicate is highly optimized by Hibernate
	 * Search and Lucene for matching against large sets of values. Filtering occurs at the index level
	 * before documents are loaded into memory.
	 *
	 * @param predicateFactory the predicate factory from the Hibernate Search session
	 * @return a predicate that filters results to only include the specified patient IDs, or a
	 *         match-none predicate if no access
	 */
	public SearchPredicate getPredicate(SearchPredicateFactory predicateFactory) {
		if (patientIds == null || patientIds.isEmpty()) {
			// Return a predicate that matches nothing if no patient IDs are provided
			// This maintains the original security-first approach
			return predicateFactory.matchNone().toPredicate();
		}
		
		// Convert String patient IDs to Integers (patient.personId is indexed as Integer)
		List<Integer> integerIds = patientIds.stream().map(Integer::parseInt).collect(Collectors.toList());
		
		// Use the Hibernate Search 6.x terms predicate which efficiently filters by multiple values
		// This replaces the old TermsFilter approach from Lucene 5.x
		return predicateFactory.terms().field(field).matchingAny(integerIds).toPredicate();
	}
	
	/**
	 * Creates a raw Lucene 8.x Query for advanced use cases requiring direct query construction.
	 * <p>
	 * This method provides an alternative to {@link #getPredicate(SearchPredicateFactory)} for
	 * scenarios where direct Lucene Query objects are needed instead of Hibernate Search predicates.
	 * Most use cases should prefer {@code getPredicate()} as it integrates better with the Hibernate
	 * Search API.
	 * <p>
	 * <strong>Lucene API Migration:</strong>
	 * <ul>
	 * <li><strong>Old (Lucene 5.x):</strong> {@code new TermsFilter(field, byteRefs)}</li>
	 * <li><strong>New (Lucene 8.x):</strong> {@code new TermInSetQuery(field, byteRefs)}</li>
	 * </ul>
	 * The {@code TermInSetQuery} is a direct replacement for {@code TermsFilter} with the same
	 * performance characteristics but updated for Lucene 8.x's Query-based architecture.
	 * <p>
	 * <strong>Note:</strong> Caching is handled automatically by Lucene 8.x and Hibernate Search 6.x
	 * internals. The old {@code CachingWrapperFilter} is no longer needed or available.
	 *
	 * @return a Lucene query that filters results to only include the specified patient IDs, or an
	 *         empty-match query if no access
	 */
	public Query createLuceneQuery() {
		if (patientIds == null || patientIds.isEmpty()) {
			// Return a query that matches nothing
			return new TermInSetQuery(field, new BytesRef[0]);
		}
		
		// Convert patient IDs to BytesRef array for TermInSetQuery
		BytesRef[] terms = patientIds.stream().map(BytesRef::new).toArray(BytesRef[]::new);
		
		// TermInSetQuery replaces the old TermsFilter
		return new TermInSetQuery(field, terms);
	}
	
}
