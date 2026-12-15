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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;

import org.hl7.fhir.r4.model.Address;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.Enumerations;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.StringType;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.Patient;
import org.openmrs.PatientIdentifier;
import org.openmrs.PersonAddress;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonAttributeType;
import org.openmrs.PersonName;
import org.openmrs.module.fhir2.api.translators.GenderTranslator;
import org.openmrs.module.fhir2.api.translators.PatientIdentifierTranslator;
import org.openmrs.module.fhir2.api.translators.PersonAddressTranslator;
import org.openmrs.module.fhir2.api.translators.PersonAttributeTranslator;
import org.openmrs.module.fhir2.api.translators.PersonNameTranslator;

@RunWith(MockitoJUnitRunner.Silent.class)
public class PatientTranslatorImplElementSelectionTest extends BaseElementSelectionTranslatorTest {
	
	@Mock
	private PatientIdentifierTranslator identifierTranslator;
	
	@Mock
	private PersonNameTranslator nameTranslator;
	
	@Mock
	private GenderTranslator genderTranslator;
	
	@Mock
	private PersonAddressTranslator addressTranslator;
	
	@Mock
	private PersonAttributeTranslator personAttributeTranslator;
	
	private PatientTranslatorImpl patientTranslator;
	
	private Patient patient;
	
	@Before
	public void setup() {
		patientTranslator = spy(new PatientTranslatorImpl());
		patientTranslator.setIdentifierTranslator(identifierTranslator);
		patientTranslator.setNameTranslator(nameTranslator);
		patientTranslator.setGenderTranslator(genderTranslator);
		patientTranslator.setAddressTranslator(addressTranslator);
		patientTranslator.setBirthDateTranslator(new BirthDateTranslatorImpl());
		patientTranslator.setPersonAttributeTranslator(personAttributeTranslator);
		patientTranslator.setFhirRequestContext(fhirRequestContext);
		
		when(identifierTranslator.toFhirResource(any()))
		        .thenReturn((Identifier) new Identifier().setValue("100-8").setId("identifier-uuid"));
		when(nameTranslator.toFhirResource(any()))
		        .thenReturn((HumanName) new HumanName().setFamily("Doe").setId("name-uuid"));
		when(genderTranslator.toFhirResource(any())).thenReturn(Enumerations.AdministrativeGender.FEMALE);
		when(addressTranslator.toFhirResource(any()))
		        .thenReturn((Address) new Address().setCity("Kampala").setId("address-uuid"));
		when(personAttributeTranslator.toFhirResource(any()))
		        .thenReturn(new Extension("http://example.org/attribute", new StringType("value")));
		// stubbed on the spy because the real lookup needs a running OpenMRS context
		doReturn(Collections.singletonList((ContactPoint) new ContactPoint().setValue("555-1234").setId("telecom-uuid")))
		        .when(patientTranslator).getPatientContactDetails(any());
		
		patient = new Patient();
		patient.setUuid("123d64e4-7f13-4b6e-a51b-0e5f9e0c4b1e");
		patient.setGender("F");
		patient.addIdentifier(new PatientIdentifier());
		patient.addName(new PersonName("Jane", null, "Doe"));
		PersonAddress address = new PersonAddress();
		address.setCityVillage("Kampala");
		patient.addAddress(address);
		patient.addAttribute(new PersonAttribute(new PersonAttributeType(), "value"));
	}
	
	@Override
	protected String getResourceType() {
		return "Patient";
	}
	
	@Override
	protected Resource translate() {
		return patientTranslator.toFhirResource(patient);
	}
	
	@Override
	protected Collection<String> getSkippableElements() {
		return Arrays.asList("identifier", "name", "address", "extension", "telecom");
	}
}
