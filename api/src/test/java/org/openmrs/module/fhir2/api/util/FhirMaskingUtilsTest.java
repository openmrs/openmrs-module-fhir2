/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Reference;
import org.junit.jupiter.api.Test;
import org.openmrs.Patient;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils.MaskKind;

/**
 * Deliberately not context sensitive. Everything here has to hold with no session and no published
 * authentication, because that is how a unit test of this module - or of a module depending on it -
 * translates an object it built itself, and asking the rules there would fail on the absence of a
 * service context rather than answer.
 */
public class FhirMaskingUtilsTest {
	
	@Test
	public void isRefused_shouldReturnFalseWithNoSessionAndNoAuthentication() {
		Patient patient = new Patient();
		patient.setUuid("61b38324-e2fd-4feb-95b7-9e9a2a4400df");
		
		assertThat(FhirMaskingUtils.isRefused(patient), is(false));
	}
	
	@Test
	public void isRefused_shouldReturnFalseForNullAndForWhatIsNotAnOpenmrsObject() {
		assertThat(FhirMaskingUtils.isRefused(null), is(false));
		assertThat(FhirMaskingUtils.isRefused("a string is not a record a rule can refuse"), is(false));
	}
	
	@Test
	public void maskedReference_shouldCarryTheReasonAndNothingElse() {
		Reference reference = FhirMaskingUtils.maskedReference();
		
		assertThat(FhirMaskingUtils.isMasked(reference), is(true));
		assertThat(
		    ((CodeType) reference.getExtensionByUrl(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI).getValue()).getValue(),
		    equalTo(FhirConstants.DATA_ABSENT_REASON_MASKED));
		// the type alone is a disclosure, and a mask's uuid points at no record
		assertThat(reference.getReference(), is(nullValue()));
		assertThat(reference.getType(), is(nullValue()));
		assertThat(reference.getDisplay(), is(nullValue()));
		assertThat(reference.hasIdentifier(), is(false));
	}
	
	@Test
	public void maskedCodeableConcept_shouldCarryTheReasonAndNothingElse() {
		CodeableConcept codeableConcept = FhirMaskingUtils.maskedCodeableConcept();
		
		assertThat(FhirMaskingUtils.isMasked(codeableConcept), is(true));
		assertThat(codeableConcept.getText(), is(nullValue()));
		assertThat(codeableConcept.getCoding(), is(org.hamcrest.Matchers.empty()));
	}
	
	@Test
	public void containsMask_shouldFindAMaskNestedAnywhereInAResource() {
		org.hl7.fhir.r4.model.Encounter encounter = new org.hl7.fhir.r4.model.Encounter();
		encounter.setSubject(new Reference("Patient/61b38324-e2fd-4feb-95b7-9e9a2a4400df"));
		
		assertThat(FhirMaskingUtils.containsMask(encounter), is(false));
		
		// two levels down and inside a repeating element, which is where a withheld location sits
		encounter.addLocation().setLocation(FhirMaskingUtils.maskedReference());
		
		assertThat(FhirMaskingUtils.containsMask(encounter), is(true));
	}
	
	@Test
	public void containsMask_shouldFindAWithheldDisplayOnAnOtherwiseUsableReference() {
		org.hl7.fhir.r4.model.Encounter encounter = new org.hl7.fhir.r4.model.Encounter();
		Reference performer = new Reference("Practitioner/61b38324-e2fd-4feb-95b7-9e9a2a4400df");
		encounter.addParticipant().setIndividual(performer);
		
		assertThat(FhirMaskingUtils.containsMask(encounter), is(false));
		
		// the mask is on the display's own element, not on the reference, so a shallow check would miss it
		FhirMaskingUtils.maskDisplay(performer);
		
		assertThat(FhirMaskingUtils.containsMask(encounter), is(true));
	}
	
	@Test
	public void containsMask_shouldReturnFalseForNull() {
		assertThat(FhirMaskingUtils.containsMask(null), is(false));
	}
	
	@Test
	public void maskKind_shouldTellAWithheldDisplayApartFromAWithheldElement() {
		org.hl7.fhir.r4.model.Encounter encounter = new org.hl7.fhir.r4.model.Encounter();
		
		assertThat(FhirMaskingUtils.maskKind(encounter), is(MaskKind.NONE));
		
		// a withheld display loses nothing on a write: the reference still carries its uuid, so the
		// inbound translator resolves it to the record it always did
		Reference performer = new Reference("Practitioner/61b38324-e2fd-4feb-95b7-9e9a2a4400df");
		encounter.addParticipant().setIndividual(FhirMaskingUtils.maskDisplay(performer));
		
		assertThat(FhirMaskingUtils.maskKind(encounter), is(MaskKind.DISPLAY_ONLY));
		
		// a withheld element holds no uuid at all, so writing it back clears what it stood for
		encounter.addLocation().setLocation(FhirMaskingUtils.maskedReference());
		
		assertThat(FhirMaskingUtils.maskKind(encounter), is(MaskKind.WITHHELD_ELEMENT));
	}
	
	@Test
	public void maskKind_shouldReportAWithheldElementWhateverOrderItIsFoundIn() {
		// the walk must not settle for the first thing it sees: a display earlier in the tree than a
		// withheld element would otherwise decide the answer, and the write would go through
		org.hl7.fhir.r4.model.Encounter withheldFirst = new org.hl7.fhir.r4.model.Encounter();
		withheldFirst.addLocation().setLocation(FhirMaskingUtils.maskedReference());
		withheldFirst.addParticipant().setIndividual(
		    FhirMaskingUtils.maskDisplay(new Reference("Practitioner/61b38324-e2fd-4feb-95b7-9e9a2a4400df")));
		
		assertThat(FhirMaskingUtils.maskKind(withheldFirst), is(MaskKind.WITHHELD_ELEMENT));
		
		org.hl7.fhir.r4.model.Encounter displayFirst = new org.hl7.fhir.r4.model.Encounter();
		displayFirst.addParticipant().setIndividual(
		    FhirMaskingUtils.maskDisplay(new Reference("Practitioner/61b38324-e2fd-4feb-95b7-9e9a2a4400df")));
		displayFirst.addLocation().setLocation(FhirMaskingUtils.maskedReference());
		
		assertThat(FhirMaskingUtils.maskKind(displayFirst), is(MaskKind.WITHHELD_ELEMENT));
	}
	
	@Test
	public void maskDisplay_shouldWithholdOnlyTheDisplay() {
		Reference reference = new Reference().setReference("Practitioner/61b38324-e2fd-4feb-95b7-9e9a2a4400df")
		        .setType("Practitioner");
		
		FhirMaskingUtils.maskDisplay(reference);
		
		// the reference stays usable: the practitioner was never the record that was refused
		assertThat(reference.getReference(), equalTo("Practitioner/61b38324-e2fd-4feb-95b7-9e9a2a4400df"));
		assertThat(reference.getDisplay(), is(nullValue()));
		assertThat(reference.getDisplayElement().hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI), is(true));
		// the mask is on the display, not on the reference, so the whole element is not masked
		assertThat(FhirMaskingUtils.isMasked(reference), is(false));
	}
}
