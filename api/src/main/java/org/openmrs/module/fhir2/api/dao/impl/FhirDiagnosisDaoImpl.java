/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.dao.impl;

import javax.annotation.Nonnull;
import javax.persistence.criteria.CriteriaBuilder;
import javax.persistence.criteria.Join;
import javax.persistence.criteria.Path;
import javax.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import ca.uhn.fhir.model.api.TemporalPrecisionEnum;
import ca.uhn.fhir.rest.param.DateParam;
import ca.uhn.fhir.rest.param.DateRangeParam;
import ca.uhn.fhir.rest.param.ParamPrefixEnum;
import ca.uhn.fhir.rest.param.QuantityAndListParam;
import ca.uhn.fhir.rest.param.ReferenceAndListParam;
import ca.uhn.fhir.rest.param.TokenAndListParam;
import ca.uhn.fhir.rest.param.TokenOrListParam;
import ca.uhn.fhir.rest.param.TokenParam;
import org.openmrs.Diagnosis;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.dao.FhirDiagnosisDao;
import org.openmrs.module.fhir2.api.dao.internals.OpenmrsFhirCriteriaContext;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.springframework.stereotype.Component;

@Component
public class FhirDiagnosisDaoImpl extends BaseFhirDao<Diagnosis> implements FhirDiagnosisDao {
	
	@Override
	protected <U> void setupSearchParams(@Nonnull OpenmrsFhirCriteriaContext<Diagnosis, U> criteriaContext,
	        @Nonnull SearchParameterMap theParams) {
		theParams.getParameters().forEach(entry -> {
			switch (entry.getKey()) {
				case FhirConstants.PATIENT_REFERENCE_SEARCH_HANDLER:
					entry.getValue().forEach(param -> getSearchQueryHelper().handlePatientReference(criteriaContext,
					    (ReferenceAndListParam) param.getParam(), "patient"));
					break;
				case FhirConstants.ENCOUNTER_REFERENCE_SEARCH_HANDLER:
					entry.getValue().forEach(param -> getSearchQueryHelper().handleEncounterReference(criteriaContext,
					    (ReferenceAndListParam) param.getParam(), "encounter"));
					break;
				case FhirConstants.CODED_SEARCH_HANDLER:
					entry.getValue()
					        .forEach(param -> handleDiagnosisCode(criteriaContext, (TokenAndListParam) param.getParam()));
					break;
				case FhirConstants.CONDITION_CLINICAL_STATUS_HANDLER:
					entry.getValue()
					        .forEach(param -> handleClinicalStatus(criteriaContext, (TokenAndListParam) param.getParam()));
					break;
				case FhirConstants.DATE_RANGE_SEARCH_HANDLER:
					entry.getValue().forEach(
					    param -> handleDateRange(criteriaContext, param.getPropertyName(), (DateRangeParam) param.getParam()));
					break;
				case FhirConstants.QUANTITY_SEARCH_HANDLER:
					entry.getValue()
					        .forEach(param -> handleOnsetAge(criteriaContext, (QuantityAndListParam) param.getParam()));
					break;
				case FhirConstants.COMMON_SEARCH_HANDLER:
					handleCommonSearchParameters(criteriaContext, entry.getValue()).ifPresent(criteriaContext::addPredicate);
					break;
			}
		});
	}
	
	protected <U> void handleDiagnosisCode(@Nonnull OpenmrsFhirCriteriaContext<Diagnosis, U> context,
	        TokenAndListParam code) {
		if (code != null && code.size() > 0) {
			Join<?, ?> codedOrFreeTextJoin = context.addJoin("diagnosis", "diag");
			Join<?, ?> codedJoin = context.addJoin(codedOrFreeTextJoin, "coded", "dc");
			getSearchQueryHelper().handleCodeableConcept(context, code, codedJoin, "dmap", "dterm")
			        .ifPresent(context::addPredicate);
		}
	}
	
	private <U> void handleClinicalStatus(OpenmrsFhirCriteriaContext<Diagnosis, U> criteriaContext,
	        TokenAndListParam clinicalStatus) {
		if (clinicalStatus == null || clinicalStatus.getValuesAsQueryTokens().isEmpty()) {
			return;
		}
		
		boolean matches = clinicalStatus.getValuesAsQueryTokens().stream().allMatch(this::matchesUnknownClinicalStatus);
		if (!matches) {
			criteriaContext.addPredicate(criteriaContext.getCriteriaBuilder().disjunction());
		}
	}
	
	private boolean matchesUnknownClinicalStatus(TokenOrListParam orList) {
		if (orList == null || orList.getValuesAsQueryTokens().isEmpty()) {
			return true;
		}
		
		return orList.getValuesAsQueryTokens().stream().anyMatch(this::isUnknownClinicalStatusToken);
	}
	
	private boolean isUnknownClinicalStatusToken(TokenParam token) {
		if (token == null) {
			return false;
		}
		
		String system = token.getSystem();
		if (system != null && !system.isEmpty() && !FhirConstants.CONDITION_CLINICAL_SYSTEM_URI.equals(system)) {
			return false;
		}
		
		return "unknown".equalsIgnoreCase(token.getValue());
	}
	
	private <U> void handleDateRange(OpenmrsFhirCriteriaContext<Diagnosis, U> criteriaContext, String propertyName,
	        DateRangeParam dateRange) {
		if (dateRange == null || dateRange.isEmpty()) {
			return;
		}
		
		if ("onsetDate".equals(propertyName)) {
			criteriaContext.addPredicate(criteriaContext.getCriteriaBuilder().disjunction());
			return;
		}
		
		if ("dateCreated".equals(propertyName)) {
			Join<?, ?> encounterJoin = criteriaContext.addJoin("encounter", "encounter");
			Path<Date> encounterDatetime = encounterJoin.get("encounterDatetime");
			CriteriaBuilder cb = criteriaContext.getCriteriaBuilder();
			List<Predicate> predicates = new ArrayList<>();
			
			Predicate lower = toDatePredicate(cb, encounterDatetime, dateRange.getLowerBound(),
			    ParamPrefixEnum.GREATERTHAN_OR_EQUALS);
			if (lower != null) {
				predicates.add(lower);
			}
			
			Predicate upper = toDatePredicate(cb, encounterDatetime, dateRange.getUpperBound(),
			    ParamPrefixEnum.LESSTHAN_OR_EQUALS);
			if (upper != null) {
				predicates.add(upper);
			}
			
			if (!predicates.isEmpty()) {
				criteriaContext.addPredicate(cb.and(predicates.toArray(new Predicate[0])));
			}
		}
	}
	
	private Predicate toDatePredicate(CriteriaBuilder cb, Path<Date> path, DateParam param, ParamPrefixEnum defaultPrefix) {
		if (param == null || param.getValue() == null) {
			return null;
		}
		
		Date start = param.getValue();
		Date end = exclusiveEnd(start, param.getPrecision());
		ParamPrefixEnum prefix = param.getPrefix() != null ? param.getPrefix() : defaultPrefix;
		
		switch (prefix) {
			case GREATERTHAN:
				return cb.greaterThanOrEqualTo(path, end);
			case GREATERTHAN_OR_EQUALS:
			case STARTS_AFTER:
				return cb.greaterThanOrEqualTo(path, start);
			case LESSTHAN:
				return cb.lessThan(path, start);
			case LESSTHAN_OR_EQUALS:
			case ENDS_BEFORE:
				return cb.lessThan(path, end);
			case NOT_EQUAL:
				return cb.or(cb.lessThan(path, start), cb.greaterThanOrEqualTo(path, end));
			case EQUAL:
			default:
				return cb.and(cb.greaterThanOrEqualTo(path, start), cb.lessThan(path, end));
		}
	}
	
	private Date exclusiveEnd(Date start, TemporalPrecisionEnum precision) {
		Calendar cal = Calendar.getInstance();
		cal.setTime(start);
		if (precision == TemporalPrecisionEnum.YEAR) {
			cal.add(Calendar.YEAR, 1);
		} else if (precision == TemporalPrecisionEnum.MONTH) {
			cal.add(Calendar.MONTH, 1);
		} else if (precision == TemporalPrecisionEnum.DAY) {
			cal.add(Calendar.DAY_OF_MONTH, 1);
		} else if (precision == TemporalPrecisionEnum.MINUTE) {
			cal.add(Calendar.MINUTE, 1);
		} else if (precision == TemporalPrecisionEnum.SECOND) {
			cal.add(Calendar.SECOND, 1);
		} else {
			cal.add(Calendar.MILLISECOND, 1);
		}
		return cal.getTime();
	}
	
	private <U> void handleOnsetAge(OpenmrsFhirCriteriaContext<Diagnosis, U> criteriaContext,
	        QuantityAndListParam onsetAge) {
		if (onsetAge == null || onsetAge.getValuesAsQueryTokens().isEmpty()) {
			return;
		}
		
		criteriaContext.addPredicate(criteriaContext.getCriteriaBuilder().disjunction());
	}
}
