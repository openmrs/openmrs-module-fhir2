/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.masking;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.iterableWithSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import ca.uhn.fhir.rest.api.server.IBundleProvider;
import ca.uhn.fhir.rest.param.TokenAndListParam;
import ca.uhn.fhir.rest.param.TokenParam;
import ca.uhn.fhir.rest.server.exceptions.ForbiddenOperationException;
import ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.DiagnosticReport;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.ValueSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Concept;
import org.openmrs.ConceptNumeric;
import org.openmrs.Encounter;
import org.openmrs.EncounterType;
import org.openmrs.Location;
import org.openmrs.Obs;
import org.openmrs.PatientIdentifier;
import org.openmrs.PatientIdentifierType;
import org.openmrs.Person;
import org.openmrs.Provider;
import org.openmrs.Relationship;
import org.openmrs.api.context.Context;
import org.openmrs.module.fhir2.BaseFhirContextSensitiveTest;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirEncounterService;
import org.openmrs.module.fhir2.api.FhirObservationService;
import org.openmrs.module.fhir2.api.FhirPatientService;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.FhirRelatedPersonService;
import org.openmrs.module.fhir2.api.dao.FhirPatientDao;
import org.openmrs.module.fhir2.api.search.SearchQuery;
import org.openmrs.module.fhir2.api.search.SearchQueryInclude;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.ConceptTranslator;
import org.openmrs.module.fhir2.api.translators.DiagnosticReportTranslator;
import org.openmrs.module.fhir2.api.translators.ObservationReferenceRangeTranslator;
import org.openmrs.module.fhir2.api.translators.PatientTranslator;
import org.openmrs.module.fhir2.api.translators.ValueSetTranslator;
import org.openmrs.module.fhir2.api.translators.impl.ReferenceHandlingTranslator;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;
import org.openmrs.module.fhir2.model.FhirDiagnosticReport;
import org.openmrs.security.AuthorizationRules;
import org.openmrs.security.OpenmrsPermissionEvaluator;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * What a {@link org.openmrs.security.DomainObjectAuthorizationRule} does to a FHIR read, and to a
 * write of a record it refuses. Every test here disarms its own rule and asserts the same operation
 * then succeeds, so a check that stops being made fails the test rather than passing it quietly.
 */
public class FhirMaskingContextSensitiveTest extends BaseFhirContextSensitiveTest {
	
	private static final String PATIENT_UUID = "da7f524f-27ce-4bb2-86d6-6d1d05312bd5"; // patient 2, standard test dataset
	
	private static final String RELATIONSHIP_UUID = "c18717dd-5d78-4a0e-84fc-ee62c5f0676a"; // person 502 to patient 2
	
	private static final String OBS_UUID = "39fb7f47-e80a-4056-9285-bd798be13c63"; // 50.0 kg, concept 5089
	
	private static final String NUMERIC_CONCEPT_UUID = "c607c80f-1ea9-4da3-bb88-6276ce8868dd"; // WEIGHT (KG)
	
	private static final int NUMERIC_CONCEPT_ID = 5089; // the same concept, for getConceptNumeric
	
	private static final String CONCEPT_SET_UUID = "0f97e14e-cdc2-49ac-9255-b5126f8a5147"; // concept 23, a set
	
	private static final String SET_MEMBER_CONCEPT_UUID = "0dde1358-7fcf-4341-a330-f119241a46e8"; // concept 18, in it
	
	private static final int START_INDEX = 0;
	
	private static final int END_INDEX = 10;
	
	@Autowired
	private OpenmrsPermissionEvaluator evaluator;
	
	@Autowired
	private FhirPatientService patientService;
	
	@Autowired
	private FhirEncounterService encounterService;
	
	@Autowired
	private FhirPractitionerService practitionerService;
	
	@Autowired
	private FhirRelatedPersonService relatedPersonService;
	
	@Autowired
	private FhirObservationService observationService;
	
	@Autowired
	private ConceptTranslator conceptTranslator;
	
	@Autowired
	private DiagnosticReportTranslator diagnosticReportTranslator;
	
	@Autowired
	private ValueSetTranslator valueSetTranslator;
	
	@Autowired
	private ObservationReferenceRangeTranslator referenceRangeTranslator;
	
	@Autowired
	private PatientTranslator patientTranslator;
	
	@Autowired
	private FhirPatientDao patientDao;
	
	@Autowired
	private SearchQueryInclude<org.hl7.fhir.r4.model.Patient> searchQueryInclude;
	
	@Autowired
	private SearchQuery<org.openmrs.Patient, org.hl7.fhir.r4.model.Patient, FhirPatientDao, PatientTranslator, SearchQueryInclude<org.hl7.fhir.r4.model.Patient>> searchQuery;
	
	private MaskingTestRule patientRule;
	
	private MaskingTestRule personRule;
	
	private MaskingTestRule conceptRule;
	
	private MaskingTestRule locationRule;
	
	private MaskingTestRule providerRule;
	
	private MaskingTestRule obsRule;
	
	private MaskingTestRule encounterTypeRule;
	
	private MaskingTestRule identifierRule;
	
	private MaskingTestRule identifierTypeRule;
	
	@BeforeEach
	public void registerRules() {
		patientRule = new MaskingTestRule(org.openmrs.Patient.class, null);
		personRule = new MaskingTestRule(Person.class, null);
		conceptRule = new MaskingTestRule(Concept.class, null);
		locationRule = new MaskingTestRule(Location.class, null);
		providerRule = new MaskingTestRule(Provider.class, null);
		obsRule = new MaskingTestRule(Obs.class, null);
		encounterTypeRule = new MaskingTestRule(EncounterType.class, null);
		identifierRule = new MaskingTestRule(PatientIdentifier.class, null);
		identifierTypeRule = new MaskingTestRule(PatientIdentifierType.class, null);
		AuthorizationRules.register(evaluator, patientRule, personRule, conceptRule, locationRule, providerRule, obsRule,
		    encounterTypeRule, identifierRule, identifierTypeRule);
	}
	
	@AfterEach
	public void unregisterRules() {
		// the evaluator is a singleton of the context the whole suite shares, so a rule left behind is a
		// rule every later test in the JVM has
		AuthorizationRules.unregister(evaluator, patientRule, personRule, conceptRule, locationRule, providerRule, obsRule,
		    encounterTypeRule, identifierRule, identifierTypeRule);
	}
	
	@Test
	public void get_shouldReportARefusedPatientAsNotFound() {
		patientRule.deniedUuid = PATIENT_UUID;
		
		// the same answer a uuid nobody has gets: anything else would confirm that this one exists
		assertThrows(ResourceNotFoundException.class, () -> patientService.get(PATIENT_UUID));
		
		patientRule.deniedUuid = null;
		
		assertThat(patientService.get(PATIENT_UUID), is(notNullValue()));
	}
	
	@Test
	public void update_shouldRefuseToWriteToARefusedPatient() {
		org.hl7.fhir.r4.model.Patient fhirPatient = patientService.get(PATIENT_UUID);
		
		patientRule.deniedUuid = PATIENT_UUID;
		
		// a user who cannot be shown the record must not be able to overwrite it either
		assertThrows(ResourceNotFoundException.class, () -> patientService.update(PATIENT_UUID, fhirPatient));
		
		patientRule.deniedUuid = null;
		
		assertThat(patientService.update(PATIENT_UUID, fhirPatient), is(notNullValue()));
	}
	
	@Test
	public void delete_shouldRefuseToVoidARefusedPatientAndLeaveItIntact() {
		patientRule.deniedUuid = PATIENT_UUID;
		
		assertThrows(ResourceNotFoundException.class, () -> patientService.delete(PATIENT_UUID));
		
		patientRule.deniedUuid = null;
		
		// the point of the test: the rules are asked before the void, not after. getDao().delete(uuid)
		// returns what it voided, so checking its result would refuse a record that was already gone
		assertThat(Context.getPatientService().getPatientByUuid(PATIENT_UUID).getVoided(), is(false));
		
		patientService.delete(PATIENT_UUID);
		
		assertThat(Context.getPatientService().getPatientByUuid(PATIENT_UUID).getVoided(), is(true));
	}
	
	/**
	 * The round trip that would otherwise destroy what was hidden. A client reads a resource whose
	 * location it may not see, changes nothing, and writes it back; the mask it echoes carries no uuid,
	 * so the inbound translator resolves it to null and {@code encounter_location_id} is nullable,
	 * which means nothing downstream would have objected.
	 */
	@Test
	public void update_shouldRefuseToWriteBackAResourceWhoseReferenceIsHiddenRatherThanClearIt() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		Encounter encounter = Context.getEncounterService().getEncountersByPatient(patient).get(0);
		String encounterUuid = encounter.getUuid();
		String locationUuid = encounter.getLocation().getUuid();
		
		locationRule.deniedUuid = locationUuid;
		
		org.hl7.fhir.r4.model.Encounter read = encounterService.get(encounterUuid);
		
		assertThat(FhirMaskingUtils.containsMask(read), is(true));
		assertThrows(ForbiddenOperationException.class, () -> encounterService.update(encounterUuid, read));
		
		locationRule.deniedUuid = null;
		Context.flushSession();
		Context.clearSession();
		
		// the location is still there, which is the whole point: refusing the write is what keeps it
		assertThat(Context.getEncounterService().getEncounterByUuid(encounterUuid).getLocation().getUuid(),
		    equalTo(locationUuid));
		
		// and with nothing hidden the same write goes through as it always did
		org.hl7.fhir.r4.model.Encounter unmasked = encounterService.get(encounterUuid);
		assertThat(FhirMaskingUtils.containsMask(unmasked), is(false));
		assertThat(encounterService.update(encounterUuid, unmasked), is(notNullValue()));
	}
	
	/**
	 * The {@code _include} path, which reads by a collection of uuids rather than one. A refused record
	 * is left out of the included set instead of refusing the whole request: the entries the caller
	 * asked for are still theirs to read.
	 */
	@Test
	public void get_shouldLeaveARefusedRecordOutOfAnInclude() {
		List<String> uuids = Context.getPatientService().getAllPatients().stream().map(org.openmrs.Patient::getUuid)
		        .filter(uuid -> !PATIENT_UUID.equals(uuid)).limit(1).collect(Collectors.toList());
		assertThat(uuids, is(not(org.hamcrest.Matchers.empty())));
		
		List<String> both = new ArrayList<>(uuids);
		both.add(PATIENT_UUID);
		
		patientRule.deniedUuid = PATIENT_UUID;
		
		List<org.hl7.fhir.r4.model.Patient> included = patientService.get(both);
		
		assertThat(included, is(iterableWithSize(1)));
		assertThat(included.get(0).getIdElement().getIdPart(), equalTo(uuids.get(0)));
		
		patientRule.deniedUuid = null;
		
		assertThat(patientService.get(both), is(iterableWithSize(2)));
	}
	
	/**
	 * Pins that a withheld reference carries no display. Without the early return in
	 * {@code createLocationReference} the name would be written onto the mask, which is the one place
	 * the masking is most easily undone by accident.
	 */
	@Test
	public void createLocationReference_shouldWithholdTheNameOfARefusedLocation() {
		Location location = Context.getLocationService().getAllLocations().get(0);
		locationRule.deniedUuid = location.getUuid();
		
		Reference masked = ReferenceHandlingTranslator.createLocationReference(location);
		
		assertThat(FhirMaskingUtils.isMasked(masked), is(true));
		assertThat(masked.getDisplay(), is(nullValue()));
		assertThat(masked.getReference(), is(nullValue()));
		
		locationRule.deniedUuid = null;
		
		assertThat(ReferenceHandlingTranslator.createLocationReference(location).getDisplay(), is(notNullValue()));
	}
	
	/**
	 * The same for a provider, which also carries an identifier - so this pins that neither the name
	 * nor the identifier is written onto the mask.
	 */
	@Test
	public void createPractitionerReference_shouldWithholdTheNameAndIdentifierOfARefusedProvider() {
		Provider provider = Context.getProviderService().getAllProviders().stream()
		        .filter(candidate -> candidate.getPerson() != null && candidate.getIdentifier() != null).findFirst()
		        .orElse(null);
		assertThat(provider, is(notNullValue()));
		
		providerRule.deniedUuid = provider.getUuid();
		
		Reference masked = ReferenceHandlingTranslator.createPractitionerReference(provider);
		
		assertThat(FhirMaskingUtils.isMasked(masked), is(true));
		assertThat(masked.getDisplay(), is(nullValue()));
		assertThat(masked.hasIdentifier(), is(false));
		
		providerRule.deniedUuid = null;
		
		assertThat(ReferenceHandlingTranslator.createPractitionerReference(provider).hasIdentifier(), is(true));
	}
	
	/**
	 * The ticket's derived-values item on a resource rather than a reference: a practitioner's name,
	 * gender and birth date all come off its {@code Person}, which a rule can refuse while allowing the
	 * provider.
	 */
	@Test
	public void get_shouldWithholdWhatAPractitionerReadsOffARefusedPerson() {
		Provider provider = Context.getProviderService().getAllProviders().stream()
		        .filter(candidate -> candidate.getPerson() != null && !candidate.getPerson().getNames().isEmpty())
		        .findFirst().orElse(null);
		assertThat(provider, is(notNullValue()));
		
		personRule.deniedUuid = provider.getPerson().getUuid();
		
		org.hl7.fhir.r4.model.Practitioner withheld = practitionerService.get(provider.getUuid());
		
		// the provider itself was never refused, so the resource is still served - but nothing read off
		// the person goes with it
		assertThat(withheld.getName(), is(org.hamcrest.Matchers.empty()));
		assertThat(withheld.getAddress(), is(org.hamcrest.Matchers.empty()));
		assertThat(FhirMaskingUtils.isMasked(withheld.getBirthDateElement()), is(true));
		assertThat(FhirMaskingUtils.isMasked(withheld.getGenderElement()), is(true));
		
		personRule.deniedUuid = null;
		
		assertThat(practitionerService.get(provider.getUuid()).getName(), is(not(org.hamcrest.Matchers.empty())));
	}
	
	@Test
	public void createPatientReference_shouldWithholdTheWholeReferenceForARefusedPatient() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		patientRule.deniedUuid = PATIENT_UUID;
		
		Reference masked = ReferenceHandlingTranslator.createPatientReference(patient);
		
		assertThat(FhirMaskingUtils.isMasked(masked), is(true));
		// not Patient/effaced0-..., which is what the mask's own uuid would have produced
		assertThat(masked.getReference(), is(nullValue()));
		assertThat(masked.getDisplay(), is(nullValue()));
		
		patientRule.deniedUuid = null;
		
		Reference reference = ReferenceHandlingTranslator.createPatientReference(patient);
		
		assertThat(FhirMaskingUtils.isMasked(reference), is(false));
		assertThat(reference.getReference(), equalTo(FhirConstants.PATIENT + "/" + PATIENT_UUID));
	}
	
	@Test
	public void createPractitionerReference_shouldWithholdOnlyTheDisplayWhenThePersonIsRefused() {
		Person person = Context.getPersonService().getPersonByUuid(PATIENT_UUID);
		assertThat(person, is(notNullValue()));
		
		Provider provider = new Provider();
		provider.setUuid("f9badd80-ab76-11e2-9e96-0800200c9a66");
		provider.setPerson(person);
		
		personRule.deniedUuid = person.getUuid();
		
		Reference masked = ReferenceHandlingTranslator.createPractitionerReference(provider);
		
		// the provider was never refused, so its reference stays usable - only the name it borrowed goes
		assertThat(masked.getReference(), equalTo(FhirConstants.PRACTITIONER + "/f9badd80-ab76-11e2-9e96-0800200c9a66"));
		assertThat(masked.getDisplay(), is(nullValue()));
		assertThat(masked.getDisplayElement().hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI), is(true));
		
		personRule.deniedUuid = null;
		
		Reference reference = ReferenceHandlingTranslator.createPractitionerReference(provider);
		
		assertThat(reference.getDisplay(), is(notNullValue()));
		assertThat(reference.getDisplayElement().hasExtension(FhirConstants.DATA_ABSENT_REASON_EXTENSION_URI), is(false));
	}
	
	@Test
	public void toFhirResource_shouldWithholdARefusedConceptWithoutPoisoningTheCache() {
		Concept concept = Context.getConceptService().getAllConcepts().get(0);
		conceptRule.deniedUuid = concept.getUuid();
		
		CodeableConcept masked = conceptTranslator.toFhirResource(concept);
		
		assertThat(FhirMaskingUtils.isMasked(masked), is(true));
		assertThat(masked.getText(), is(nullValue()));
		assertThat(masked.getCoding(), is(org.hamcrest.Matchers.empty()));
		
		conceptRule.deniedUuid = null;
		
		// the mask was never written to the cache, so the real value is still available to someone allowed
		// to read it - the cache is keyed by concept and shared by every user
		CodeableConcept unmasked = conceptTranslator.toFhirResource(concept);
		
		assertThat(FhirMaskingUtils.isMasked(unmasked), is(false));
		assertThat(unmasked.getCoding().size(), is(greaterThan(0)));
	}
	
	@Test
	public void search_shouldLeaveOutARefusedRowWhileStillCountingIt() {
		SearchParameterMap theParams = new SearchParameterMap().addParameter(FhirConstants.COMMON_SEARCH_HANDLER,
		    FhirConstants.ID_PROPERTY, new TokenAndListParam().addAnd(new TokenParam(PATIENT_UUID)));
		
		patientRule.deniedUuid = PATIENT_UUID;
		
		IBundleProvider refused = searchQuery.getQueryResults(theParams, patientDao, patientTranslator, searchQueryInclude);
		
		assertThat(getResources(refused), is(org.hamcrest.Matchers.empty()));
		// the count still comes from the query, because the server pages and splits by it; what a client is
		// told is decided on the way out by MaskedTotalInterceptor, which removes Bundle.total while any
		// rule is registered
		assertThat(refused.size(), is(1));
		assertThat(FhirMaskingUtils.hasRules(), is(true));
		
		patientRule.deniedUuid = null;
		
		IBundleProvider allowed = searchQuery.getQueryResults(theParams, patientDao, patientTranslator, searchQueryInclude);
		
		assertThat(getResources(allowed).size(), is(1));
		assertThat(allowed.size(), is(1));
	}
	
	/**
	 * The same derived-values case as the practitioner above, on the other resource built out of a
	 * person it does not own: a {@code RelatedPerson} is a {@code Relationship}, and its name, gender,
	 * birth date, address and identifier are all read off the person on the other end of it.
	 */
	@Test
	public void get_shouldWithholdWhatARelatedPersonReadsOffARefusedPerson() {
		Relationship relationship = Context.getPersonService().getRelationshipByUuid(RELATIONSHIP_UUID);
		assertThat(relationship, is(notNullValue()));
		assertThat(relationship.getPersonA().getNames(), is(not(org.hamcrest.Matchers.empty())));
		
		personRule.deniedUuid = relationship.getPersonA().getUuid();
		
		org.hl7.fhir.r4.model.RelatedPerson withheld = relatedPersonService.get(RELATIONSHIP_UUID);
		
		// the relationship itself was never refused, so the resource is still served
		assertThat(withheld.getIdElement().getIdPart(), equalTo(RELATIONSHIP_UUID));
		assertThat(withheld.getName(), is(org.hamcrest.Matchers.empty()));
		assertThat(withheld.getAddress(), is(org.hamcrest.Matchers.empty()));
		// the identifier is the person's own uuid, so it goes with the rest
		assertThat(withheld.getIdentifier(), is(org.hamcrest.Matchers.empty()));
		assertThat(FhirMaskingUtils.isMasked(withheld.getGenderElement()), is(true));
		assertThat(FhirMaskingUtils.isMasked(withheld.getBirthDateElement()), is(true));
		
		personRule.deniedUuid = null;
		
		org.hl7.fhir.r4.model.RelatedPerson unmasked = relatedPersonService.get(RELATIONSHIP_UUID);
		
		assertThat(unmasked.getName(), is(not(org.hamcrest.Matchers.empty())));
		assertThat(unmasked.getIdentifier(), is(not(org.hamcrest.Matchers.empty())));
		assertThat(FhirMaskingUtils.containsMask(unmasked), is(false));
	}
	
	/**
	 * {@code DiagnosticReport.result}, which the first pass of this work left out: each result is an
	 * obs of its own, and a rule can refuse one while allowing the report. The reference is withheld
	 * whole rather than dropped, because a repeating reference can carry the reason itself.
	 */
	@Test
	public void toFhirResource_shouldWithholdADiagnosticReportResultForARefusedObs() {
		Obs obs = Context.getObsService().getObsByUuid(OBS_UUID);
		assertThat(obs, is(notNullValue()));
		
		FhirDiagnosticReport report = new FhirDiagnosticReport();
		report.setUuid("5b4b1b2a-1f62-4f4d-b0cd-0cd6e6a4b8da");
		report.setResults(Collections.singleton(obs));
		
		obsRule.deniedUuid = OBS_UUID;
		
		DiagnosticReport withheld = diagnosticReportTranslator.toFhirResource(report);
		
		assertThat(withheld.getResult(), is(iterableWithSize(1)));
		assertThat(FhirMaskingUtils.isMasked(withheld.getResultFirstRep()), is(true));
		assertThat(withheld.getResultFirstRep().getReference(), is(nullValue()));
		
		obsRule.deniedUuid = null;
		
		DiagnosticReport unmasked = diagnosticReportTranslator.toFhirResource(report);
		
		assertThat(unmasked.getResultFirstRep().getReference(), equalTo(FhirConstants.OBSERVATION + "/" + obs.getUuid()));
	}
	
	/**
	 * The values an observation reads off its concept rather than off itself, here the unit. The
	 * measurement stays - it belongs to the obs, which was not refused - and the code beside it is
	 * already withheld by the concept translator.
	 * <p>
	 * The category, which is read off the concept's class, is not asserted here: the mapping table it
	 * comes from has no rows in a context-sensitive test, so the category is absent either way and an
	 * assertion on it would pass whatever the translator did.
	 */
	@Test
	public void get_shouldWithholdWhatAnObservationReadsOffARefusedConcept() {
		conceptRule.deniedUuid = NUMERIC_CONCEPT_UUID;
		
		Observation withheld = observationService.get(OBS_UUID);
		
		assertThat(FhirMaskingUtils.isMasked(withheld.getCode()), is(true));
		
		Quantity withheldValue = withheld.getValueQuantity();
		assertThat(withheldValue.getValue().doubleValue(), equalTo(50.0));
		assertThat(withheldValue.getUnit(), is(nullValue()));
		assertThat(FhirMaskingUtils.isMasked(withheldValue.getUnitElement()), is(true));
		
		conceptRule.deniedUuid = null;
		
		Observation unmasked = observationService.get(OBS_UUID);
		
		assertThat(FhirMaskingUtils.containsMask(unmasked), is(false));
		assertThat(unmasked.getValueQuantity().getUnit(), equalTo("kg"));
	}
	
	/**
	 * The reference ranges, which are the concept's own bounds rather than the observation's. Tested on
	 * the translator with an obs carrying no range of its own, since an obs that has one overrides the
	 * concept's and keeps it - a range the obs owns is not something a rule about the concept can take.
	 */
	@Test
	public void toFhirResource_shouldWithholdTheReferenceRangesOfARefusedConcept() {
		ConceptNumeric concept = Context.getConceptService().getConceptNumeric(NUMERIC_CONCEPT_ID);
		assertThat(concept.getUuid(), equalTo(NUMERIC_CONCEPT_UUID));
		
		Obs obs = new Obs();
		obs.setConcept(concept);
		obs.setValueNumeric(50.0);
		
		conceptRule.deniedUuid = NUMERIC_CONCEPT_UUID;
		
		assertThat(referenceRangeTranslator.toFhirResource(obs), is(org.hamcrest.Matchers.empty()));
		
		conceptRule.deniedUuid = null;
		
		assertThat(referenceRangeTranslator.toFhirResource(obs), is(not(org.hamcrest.Matchers.empty())));
	}
	
	/**
	 * An encounter type is a record of its own, and the type element is nothing but its uuid and its
	 * name.
	 */
	@Test
	public void get_shouldWithholdARefusedEncounterTypeOnAnEncounter() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		Encounter encounter = Context.getEncounterService().getEncountersByPatient(patient).get(0);
		assertThat(encounter.getEncounterType(), is(notNullValue()));
		
		encounterTypeRule.deniedUuid = encounter.getEncounterType().getUuid();
		
		org.hl7.fhir.r4.model.Encounter withheld = encounterService.get(encounter.getUuid());
		
		assertThat(withheld.getType(), is(iterableWithSize(1)));
		assertThat(FhirMaskingUtils.isMasked(withheld.getTypeFirstRep()), is(true));
		assertThat(withheld.getTypeFirstRep().getCoding(), is(org.hamcrest.Matchers.empty()));
		
		encounterTypeRule.deniedUuid = null;
		
		assertThat(encounterService.get(encounter.getUuid()).getTypeFirstRep().getCoding(),
		    is(not(org.hamcrest.Matchers.empty())));
	}
	
	/**
	 * Two records behind one element: the identifier, whose value belongs to the patient, and the type
	 * it is labelled with, whose name and system belong to the type. Refusing the type withholds the
	 * label and keeps the identifier; refusing the identifier leaves it out, since identifiers repeat.
	 */
	@Test
	public void get_shouldWithholdARefusedIdentifierTypeAndLeaveARefusedIdentifierOut() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		PatientIdentifier identifier = patient.getActiveIdentifiers().get(0);
		int identifierCount = patient.getActiveIdentifiers().size();
		
		identifierTypeRule.deniedUuid = identifier.getIdentifierType().getUuid();
		
		org.hl7.fhir.r4.model.Patient withheldType = patientService.get(PATIENT_UUID);
		Identifier labelled = withheldType.getIdentifier().stream()
		        .filter(candidate -> identifier.getIdentifier().equals(candidate.getValue())).findFirst().orElse(null);
		
		assertThat(labelled, is(notNullValue()));
		assertThat(FhirMaskingUtils.isMasked(labelled.getType()), is(true));
		assertThat(labelled.getSystem(), is(nullValue()));
		// the identifier it labels was never refused, so the value a client needs to find the patient stays
		assertThat(labelled.getValue(), equalTo(identifier.getIdentifier()));
		
		identifierTypeRule.deniedUuid = null;
		identifierRule.deniedUuid = identifier.getUuid();
		
		org.hl7.fhir.r4.model.Patient withheldIdentifier = patientService.get(PATIENT_UUID);
		
		assertThat(withheldIdentifier.getIdentifier(), is(iterableWithSize(identifierCount - 1)));
		assertThat(withheldIdentifier.getIdentifier().stream().map(Identifier::getValue).collect(Collectors.toList()),
		    not(org.hamcrest.Matchers.hasItem(identifier.getIdentifier())));
		
		identifierRule.deniedUuid = null;
		
		assertThat(patientService.get(PATIENT_UUID).getIdentifier(), is(iterableWithSize(identifierCount)));
	}
	
	/**
	 * A value set is a list of codes read off other concepts - their uuids, their names and their
	 * mappings - so a refused member is left out of it. There is nothing to mark withheld: an entry
	 * with no code is not a member.
	 */
	@Test
	public void toFhirResource_shouldLeaveARefusedConceptOutOfAValueSet() {
		Concept set = Context.getConceptService().getConceptByUuid(CONCEPT_SET_UUID);
		assertThat(set, is(notNullValue()));
		assertThat(set.getSet(), is(true));
		
		conceptRule.deniedUuid = SET_MEMBER_CONCEPT_UUID;
		
		ValueSet withheld = valueSetTranslator.toFhirResource(set);
		
		assertThat(codesIn(withheld), not(org.hamcrest.Matchers.hasItem(SET_MEMBER_CONCEPT_UUID)));
		assertThat(codesIn(withheld), is(not(org.hamcrest.Matchers.empty())));
		
		conceptRule.deniedUuid = null;
		
		assertThat(codesIn(valueSetTranslator.toFhirResource(set)), org.hamcrest.Matchers.hasItem(SET_MEMBER_CONCEPT_UUID));
	}
	
	private List<String> codesIn(ValueSet valueSet) {
		return valueSet.getCompose().getInclude().stream().flatMap(include -> include.getConcept().stream())
		        .map(ValueSet.ConceptReferenceComponent::getCode).collect(Collectors.toList());
	}
	
	private List<IBaseResource> getResources(IBundleProvider results) {
		return results.getResources(START_INDEX, END_INDEX);
	}
}
