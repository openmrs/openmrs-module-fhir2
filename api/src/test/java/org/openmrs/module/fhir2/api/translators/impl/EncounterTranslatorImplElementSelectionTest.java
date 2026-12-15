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
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Period;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.EncounterProvider;
import org.openmrs.EncounterType;
import org.openmrs.Location;
import org.openmrs.Patient;
import org.openmrs.Visit;
import org.openmrs.module.fhir2.api.dao.impl.FhirEncounterClassMapDaoImpl;
import org.openmrs.module.fhir2.api.translators.EncounterLocationTranslator;
import org.openmrs.module.fhir2.api.translators.EncounterParticipantTranslator;
import org.openmrs.module.fhir2.api.translators.EncounterPeriodTranslator;
import org.openmrs.module.fhir2.api.translators.EncounterReferenceTranslator;
import org.openmrs.module.fhir2.api.translators.EncounterTypeTranslator;
import org.openmrs.module.fhir2.api.translators.PatientReferenceTranslator;

@RunWith(MockitoJUnitRunner.Silent.class)
public class EncounterTranslatorImplElementSelectionTest extends BaseElementSelectionTranslatorTest {
	
	@Mock
	private EncounterParticipantTranslator participantTranslator;
	
	@Mock
	private EncounterLocationTranslator encounterLocationTranslator;
	
	@Mock
	private PatientReferenceTranslator patientReferenceTranslator;
	
	@Mock
	private EncounterReferenceTranslator<Visit> visitReferenceTranslator;
	
	@Mock
	private EncounterTypeTranslator<EncounterType> encounterTypeTranslator;
	
	@Mock
	private EncounterPeriodTranslator<org.openmrs.Encounter> encounterPeriodTranslator;
	
	@Mock
	private FhirEncounterClassMapDaoImpl encounterClassMap;
	
	private EncounterTranslatorImpl encounterTranslator;
	
	private org.openmrs.Encounter encounter;
	
	@Before
	public void setup() {
		encounterTranslator = new EncounterTranslatorImpl();
		encounterTranslator.setParticipantTranslator(participantTranslator);
		encounterTranslator.setEncounterLocationTranslator(encounterLocationTranslator);
		encounterTranslator.setPatientReferenceTranslator(patientReferenceTranslator);
		encounterTranslator.setVisitReferenceTranlator(visitReferenceTranslator);
		encounterTranslator.setEncounterTypeTranslator(encounterTypeTranslator);
		encounterTranslator.setEncounterPeriodTranslator(encounterPeriodTranslator);
		encounterTranslator.setEncounterClassMap(encounterClassMap);
		encounterTranslator.setFhirRequestContext(fhirRequestContext);
		
		when(participantTranslator.toFhirResource(any()))
		        .thenReturn(new Encounter.EncounterParticipantComponent().setIndividual(new Reference("Practitioner/1")));
		when(encounterLocationTranslator.toFhirResource(any()))
		        .thenReturn(new Encounter.EncounterLocationComponent().setLocation(new Reference("Location/1")));
		when(patientReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("Patient/1"));
		when(visitReferenceTranslator.toFhirResource(any())).thenReturn(new Reference("Encounter/2"));
		when(encounterTypeTranslator.toFhirResource(any()))
		        .thenReturn(Collections.singletonList(new CodeableConcept().setText("Adult visit")));
		when(encounterPeriodTranslator.toFhirResource(any())).thenReturn(new Period().setStart(new Date(0)));
		when(encounterClassMap.getFhirClass(any())).thenReturn("IMP");
		
		encounter = new org.openmrs.Encounter();
		encounter.setUuid("5a3e0c4a-2b9e-4c6f-9a2d-7f3c1b8e6d40");
		encounter.setEncounterType(new EncounterType());
		encounter.setPatient(new Patient());
		encounter.setVisit(new Visit());
		encounter.setLocation(new Location());
		encounter.getEncounterProviders().add(new EncounterProvider());
	}
	
	@Override
	protected String getResourceType() {
		return "Encounter";
	}
	
	@Override
	protected Resource translate() {
		return encounterTranslator.toFhirResource(encounter);
	}
	
	@Override
	protected Collection<String> getSkippableElements() {
		return Arrays.asList("type", "subject", "participant", "partOf", "location", "period", "class");
	}
}
