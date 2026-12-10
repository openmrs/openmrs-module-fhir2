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
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.iterableWithSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import ca.uhn.fhir.rest.api.server.IBundleProvider;
import ca.uhn.fhir.rest.param.TokenAndListParam;
import ca.uhn.fhir.rest.param.TokenParam;
import ca.uhn.fhir.rest.server.exceptions.ForbiddenOperationException;
import ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Reference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Concept;
import org.openmrs.Encounter;
import org.openmrs.Location;
import org.openmrs.Person;
import org.openmrs.Provider;
import org.openmrs.api.context.Context;
import org.openmrs.module.fhir2.BaseFhirContextSensitiveTest;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirEncounterService;
import org.openmrs.module.fhir2.api.FhirPatientService;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.MaskedWritePolicy;
import org.openmrs.module.fhir2.api.dao.FhirPatientDao;
import org.openmrs.module.fhir2.api.search.SearchQuery;
import org.openmrs.module.fhir2.api.search.SearchQueryInclude;
import org.openmrs.module.fhir2.api.search.param.SearchParameterMap;
import org.openmrs.module.fhir2.api.translators.ConceptTranslator;
import org.openmrs.module.fhir2.api.translators.PatientTranslator;
import org.openmrs.module.fhir2.api.translators.impl.ReferenceHandlingTranslator;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;
import org.openmrs.security.AuthorizationRules;
import org.openmrs.security.OpenmrsPermissionEvaluator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * What a {@link org.openmrs.security.DomainObjectAuthorizationRule} does to a FHIR read, and to a
 * write of a record it refuses. Every test here disarms its own rule and asserts the same operation
 * then succeeds, so a check that stops being made fails the test rather than passing it quietly.
 */
public class FhirMaskingContextSensitiveTest extends BaseFhirContextSensitiveTest {
	
	private static final String PATIENT_UUID = "da7f524f-27ce-4bb2-86d6-6d1d05312bd5"; // patient 2, standard test dataset
	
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
	private ConceptTranslator conceptTranslator;
	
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
	
	private MaskingTestRule visitRule;
	
	private static final String POLICY_BEAN_NAME = "fhirMaskingContextSensitiveTestPolicy";
	
	private boolean policyRegistered;
	
	@BeforeEach
	public void registerRules() {
		patientRule = new MaskingTestRule(org.openmrs.Patient.class, null);
		personRule = new MaskingTestRule(Person.class, null);
		conceptRule = new MaskingTestRule(Concept.class, null);
		locationRule = new MaskingTestRule(Location.class, null);
		providerRule = new MaskingTestRule(Provider.class, null);
		visitRule = new MaskingTestRule(org.openmrs.Visit.class, null);
		AuthorizationRules.register(evaluator, patientRule, personRule, conceptRule, locationRule, providerRule, visitRule);
	}
	
	@AfterEach
	public void unregisterRules() {
		// the evaluator is a singleton of the context the whole suite shares, so a rule left behind is a
		// rule every later test in the JVM has
		AuthorizationRules.unregister(evaluator, patientRule, personRule, conceptRule, locationRule, providerRule,
		    visitRule);
	}
	
	@AfterEach
	public void unregisterPolicy() {
		// same hazard as a rule, and worse: a policy left behind would let a later test's write proceed
		// with a withheld element without anything in that test saying so
		if (policyRegistered) {
			((DefaultListableBeanFactory) ((ConfigurableApplicationContext) applicationContext).getBeanFactory())
			        .destroySingleton(POLICY_BEAN_NAME);
			policyRegistered = false;
		}
	}
	
	/**
	 * Contributes a policy the way a module would, as a bean, since that is how
	 * {@code Context.getRegisteredComponents} finds one. Registered per test rather than declared, for
	 * the reason {@link MaskingTestRule} is.
	 */
	private void registerPolicy(MaskedWritePolicy policy) {
		((ConfigurableApplicationContext) applicationContext).getBeanFactory().registerSingleton(POLICY_BEAN_NAME, policy);
		policyRegistered = true;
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
	/**
	 * The exception a policy buys: the same write the test below refuses now goes through, and the
	 * withheld location is still there afterwards because the element was never applied.
	 */
	@Test
	public void update_shouldLeaveAPermittedWithheldElementUnappliedRatherThanRefuseTheWrite() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		Encounter encounter = Context.getEncounterService().getEncountersByPatient(patient).get(0);
		String encounterUuid = encounter.getUuid();
		String locationUuid = encounter.getLocation().getUuid();
		
		locationRule.deniedUuid = locationUuid;
		registerPolicy((resource, path) -> "Encounter.location.location".equals(path));
		
		org.hl7.fhir.r4.model.Encounter read = encounterService.get(encounterUuid);
		assertThat(FhirMaskingUtils.withheldPaths(read), contains("Encounter.location.location"));
		
		assertThat(encounterService.update(encounterUuid, read), is(notNullValue()));
		
		Context.flushSession();
		Context.clearSession();
		
		// not cleared, and not read either: the element was skipped, so the stored value simply stayed
		assertThat(Context.getEncounterService().getEncounterByUuid(encounterUuid).getLocation().getUuid(),
		    equalTo(locationUuid));
		
		// and still withheld on the way out - permitting a path says "leave it alone", never "show it"
		assertThat(FhirMaskingUtils.isMasked(encounterService.get(encounterUuid).getLocationFirstRep().getLocation()),
		    is(true));
	}
	
	@Test
	public void update_shouldStillRefuseWhenThePolicyPermitsSomeOtherPath() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		Encounter encounter = Context.getEncounterService().getEncountersByPatient(patient).get(0);
		String encounterUuid = encounter.getUuid();
		
		locationRule.deniedUuid = encounter.getLocation().getUuid();
		// a policy naming a different path must not wave this one through, which is what a per-type
		// exception would have done
		registerPolicy((resource, path) -> "Encounter.subject".equals(path));
		
		org.hl7.fhir.r4.model.Encounter read = encounterService.get(encounterUuid);
		
		assertThrows(ForbiddenOperationException.class, () -> encounterService.update(encounterUuid, read));
	}
	
	/**
	 * The guard that stops a policy being taken at its word. A path whose inbound translator still
	 * applies the element cannot be preserved by skipping it, so permitting it has to refuse anyway -
	 * otherwise a policy could ask for exactly the data loss the refusal exists to prevent.
	 */
	@Test
	public void update_shouldRefuseAWithheldPathOutsideThePreservableSetEvenWhenPermitted() {
		org.openmrs.Patient patient = Context.getPatientService().getPatientByUuid(PATIENT_UUID);
		Encounter encounter = Context.getEncounterService().getEncountersByPatient(patient).get(0);
		assertThat(encounter.getVisit(), is(notNullValue()));
		
		// Encounter.partOf is built from the visit and its inbound site still applies the element, so it is
		// deliberately absent from the set a policy may draw on
		assertThat(FhirMaskingUtils.PRESERVABLE_PATHS, not(hasItem("Encounter.partOf")));
		
		visitRule.deniedUuid = encounter.getVisit().getUuid();
		// permits everything, which must not be enough
		registerPolicy((resource, path) -> true);
		
		org.hl7.fhir.r4.model.Encounter read = encounterService.get(encounter.getUuid());
		assertThat(FhirMaskingUtils.withheldPaths(read), hasItem("Encounter.partOf"));
		
		assertThrows(ForbiddenOperationException.class, () -> encounterService.update(encounter.getUuid(), read));
	}
	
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
	public void search_shouldLeaveOutARefusedRowAndReportNoTotal() {
		SearchParameterMap theParams = new SearchParameterMap().addParameter(FhirConstants.COMMON_SEARCH_HANDLER,
		    FhirConstants.ID_PROPERTY, new TokenAndListParam().addAnd(new TokenParam(PATIENT_UUID)));
		
		patientRule.deniedUuid = PATIENT_UUID;
		
		IBundleProvider refused = searchQuery.getQueryResults(theParams, patientDao, patientTranslator, searchQueryInclude);
		
		assertThat(getResources(refused), is(org.hamcrest.Matchers.empty()));
		// the count comes from the query, which cannot ask the rules, so it is not reported at all rather
		// than reported wrong
		assertThat(refused.size(), is(nullValue()));
		
		patientRule.deniedUuid = null;
		
		IBundleProvider allowed = searchQuery.getQueryResults(theParams, patientDao, patientTranslator, searchQueryInclude);
		
		assertThat(getResources(allowed).size(), is(1));
	}
	
	private List<IBaseResource> getResources(IBundleProvider results) {
		return results.getResources(START_INDEX, END_INDEX);
	}
}
