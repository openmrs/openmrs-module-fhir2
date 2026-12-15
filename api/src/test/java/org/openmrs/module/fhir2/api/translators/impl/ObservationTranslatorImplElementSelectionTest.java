/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.translators.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;

import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.ConceptNumeric;
import org.openmrs.Encounter;
import org.openmrs.Obs;
import org.openmrs.Patient;
import org.openmrs.TestOrder;
import org.openmrs.module.fhir2.api.translators.ConceptTranslator;
import org.openmrs.module.fhir2.api.translators.EncounterReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationBasedOnReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationCategoryTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationEffectiveDatetimeTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationInterpretationTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationReferenceRangeTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationStatusTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationValueTranslator;
import org.openmrs.module.fhir2.api.translators.PatientReferenceTranslator;

@RunWith(MockitoJUnitRunner.Silent.class)
public class ObservationTranslatorImplElementSelectionTest extends BaseElementSelectionTranslatorTest {
	
	@Mock
	private ObservationStatusTranslator observationStatusTranslator;
	
	@Mock
	private ObservationReferenceTranslator observationReferenceTranslator;
	
	@Mock
	private ObservationValueTranslator observationValueTranslator;
	
	@Mock
	private ConceptTranslator conceptTranslator;
	
	@Mock
	private ObservationCategoryTranslator categoryTranslator;
	
	@Mock
	private EncounterReferenceTranslator<Encounter> encounterReferenceTranslator;
	
	@Mock
	private PatientReferenceTranslator patientReferenceTranslator;
	
	@Mock
	private ObservationInterpretationTranslator interpretationTranslator;
	
	@Mock
	private ObservationReferenceRangeTranslator referenceRangeTranslator;
	
	@Mock
	private ObservationBasedOnReferenceTranslator basedOnReferenceTranslator;
	
	@Mock
	private ObservationEffectiveDatetimeTranslator datetimeTranslator;
	
	private ObservationTranslatorImpl observationTranslator;
	
	private Obs obs;
	
	@Before
	public void setup() {
		observationTranslator = new ObservationTranslatorImpl();
		observationTranslator.setObservationStatusTranslator(observationStatusTranslator);
		observationTranslator.setObservationReferenceTranslator(observationReferenceTranslator);
		observationTranslator.setObservationValueTranslator(observationValueTranslator);
		observationTranslator.setConceptTranslator(conceptTranslator);
		observationTranslator.setCategoryTranslator(categoryTranslator);
		observationTranslator.setEncounterReferenceTranslator(encounterReferenceTranslator);
		observationTranslator.setPatientReferenceTranslator(patientReferenceTranslator);
		observationTranslator.setInterpretationTranslator(interpretationTranslator);
		observationTranslator.setReferenceRangeTranslator(referenceRangeTranslator);
		observationTranslator.setBasedOnReferenceTranslator(basedOnReferenceTranslator);
		observationTranslator.setDatetimeTranslator(datetimeTranslator);
		observationTranslator.setFhirRequestContext(fhirRequestContext);
		
		when(observationStatusTranslator.toFhirResource(any())).thenReturn(Observation.ObservationStatus.FINAL);
		when(observationReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("Observation/2"));
		when(observationValueTranslator.toFhirResource(any())).thenReturn(new Quantity(42));
		when(conceptTranslator.toFhirResource(any())).thenReturn(new CodeableConcept().setText("Weight"));
		when(categoryTranslator.toFhirResource(any())).thenReturn(new CodeableConcept().setText("vital-signs"));
		when(encounterReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("Encounter/1"));
		when(patientReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("Patient/1"));
		when(interpretationTranslator.toFhirResource(any())).thenReturn(new CodeableConcept().setText("Normal"));
		when(referenceRangeTranslator.toFhirResource(any())).thenReturn(
		    Collections.singletonList(new Observation.ObservationReferenceRangeComponent().setLow(new Quantity(10))));
		when(basedOnReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("ServiceRequest/1"));
		when(datetimeTranslator.toFhirResource(any())).thenReturn(new DateTimeType(new Date(0)));
		
		obs = new Obs();
		obs.setUuid("0b1e7a3c-9d4f-4e2a-8c6b-3f5d7e9a1c20");
		obs.setConcept(new ConceptNumeric());
		obs.setValueNumeric(42.0);
		obs.setEncounter(new Encounter());
		obs.setPerson(new Patient());
		obs.setOrder(new TestOrder());
		obs.setDateCreated(new Date(0));
		obs.addGroupMember(new Obs());
	}
	
	@Override
	protected String getResourceType() {
		return "Observation";
	}
	
	@Override
	protected Resource translate() {
		return observationTranslator.toFhirResource(obs);
	}
	
	@Override
	protected Collection<String> getSkippableElements() {
		return Arrays.asList("encounter", "subject", "code", "category", "hasMember", "value", "interpretation",
		    "referenceRange", "basedOn");
	}
}
