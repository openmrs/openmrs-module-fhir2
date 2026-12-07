/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.impl;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import org.hl7.fhir.r4.model.Reference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openmrs.Patient;
import org.openmrs.module.fhir2.api.MaskedWriteHandler;
import org.openmrs.module.fhir2.api.dao.FhirDao;
import org.openmrs.module.fhir2.api.translators.OpenmrsFhirTranslator;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;

/**
 * What a write to a partly withheld record does: refused by default, or handed to the
 * {@link MaskedWriteHandler} an implementation registered for that type.
 * <p>
 * A unit test rather than a context sensitive one, because what is under test is the service's own
 * wiring - whether the handler is asked, and in the right order relative to translation. Resolving
 * a real handler bean is {@code Context.getRegisteredComponents}, which the one seam here
 * overrides.
 * <p>
 * The refusal itself is not testable here and is not meant to be: it is guarded by
 * {@code FhirMaskingUtils.rulesCanApply()}, which is false with no session and no authentication,
 * so nothing is withheld from anyone in a unit test. {@code FhirMaskingContextSensitiveTest} covers
 * it, and covers it better - it asserts the hidden value survives the refused write.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.WARN)
public class BaseFhirServiceMaskedWriteTest {
	
	private static final String PATIENT_UUID = "61b38324-e2fd-4feb-95b7-9e9a2a4400df";
	
	@Mock
	private FhirDao<Patient> dao;
	
	@Mock
	private OpenmrsFhirTranslator<Patient, org.hl7.fhir.r4.model.Patient> translator;
	
	private TestService service;
	
	private Patient stored;
	
	private org.hl7.fhir.r4.model.Patient incoming;
	
	@BeforeEach
	public void setup() {
		stored = new Patient();
		stored.setUuid(PATIENT_UUID);
		
		incoming = new org.hl7.fhir.r4.model.Patient();
		incoming.setId(PATIENT_UUID);
		
		service = new TestService(dao, translator);
		
		when(dao.get(PATIENT_UUID)).thenReturn(stored);
		when(dao.createOrUpdate(any())).thenAnswer(invocation -> invocation.getArgument(0));
		when(translator.toOpenmrsType(any())).thenReturn(stored);
	}
	
	/** The representation this user would have been shown: a reference withheld. */
	private org.hl7.fhir.r4.model.Patient partlyWithheld() {
		org.hl7.fhir.r4.model.Patient shown = new org.hl7.fhir.r4.model.Patient();
		shown.setId(PATIENT_UUID);
		shown.addGeneralPractitioner(FhirMaskingUtils.maskedReference());
		return shown;
	}
	
	@Test
	public void update_shouldProceedWhenNothingIsWithheld() {
		org.hl7.fhir.r4.model.Patient shown = new org.hl7.fhir.r4.model.Patient();
		shown.setId(PATIENT_UUID);
		shown.addGeneralPractitioner(new Reference("Practitioner/" + PATIENT_UUID));
		when(translator.toFhirResource(stored)).thenReturn(shown);
		
		assertThat(service.update(PATIENT_UUID, incoming), notNullValue());
	}
	
	@Test
	public void update_shouldHandOffToTheHandlerAnImplementationRegisteredForTheType() {
		when(translator.toFhirResource(stored)).thenReturn(partlyWithheld());
		RecordingHandler handler = new RecordingHandler();
		service.handler = handler;

		assertThat(service.update(PATIENT_UUID, incoming), notNullValue());

		// captured off the stored record before translation, put back on the translated one after, so what
		// was withheld is neither cleared by the write nor reported back in the response
		assertThat(handler.captured, is(true));
		assertThat(handler.restoredWith, equalTo(RecordingHandler.SNAPSHOT));
		assertThat(handler.capturedBeforeRestore, is(true));
	}
	
	private static class RecordingHandler implements MaskedWriteHandler<Patient> {
		
		private static final String SNAPSHOT = "what the caller was not shown";
		
		private boolean captured;
		
		private boolean capturedBeforeRestore;
		
		private Object restoredWith;
		
		@Override
		public Class<Patient> getTargetType() {
			return Patient.class;
		}
		
		@Override
		public Object capture(Patient existingObject) {
			captured = true;
			return SNAPSHOT;
		}
		
		@Override
		public void restore(Patient object, Object captured) {
			this.capturedBeforeRestore = this.captured;
			this.restoredWith = captured;
		}
	}
	
	private static class TestService extends BaseFhirService<org.hl7.fhir.r4.model.Patient, Patient> {
		
		private final FhirDao<Patient> dao;
		
		private final OpenmrsFhirTranslator<Patient, org.hl7.fhir.r4.model.Patient> translator;
		
		private MaskedWriteHandler<Patient> handler;
		
		private TestService(FhirDao<Patient> dao, OpenmrsFhirTranslator<Patient, org.hl7.fhir.r4.model.Patient> translator) {
			this.dao = dao;
			this.translator = translator;
		}
		
		@Override
		protected FhirDao<Patient> getDao() {
			return dao;
		}
		
		@Override
		protected OpenmrsFhirTranslator<Patient, org.hl7.fhir.r4.model.Patient> getTranslator() {
			return translator;
		}
		
		/** The seam: resolving a real handler is a bean lookup, which wants a running context. */
		@Override
		protected MaskedWriteHandler<Patient> maskedWriteHandler(Patient object) {
			return handler;
		}
		
		/** ValidateUtil wants a service context, and what it would validate is not under test here. */
		@Override
		protected void validateObject(Patient object) {
		}
	}
}
