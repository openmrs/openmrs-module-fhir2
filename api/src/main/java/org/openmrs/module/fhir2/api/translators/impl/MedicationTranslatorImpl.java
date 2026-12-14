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

import static lombok.AccessLevel.PROTECTED;
import static org.openmrs.module.fhir2.api.translators.impl.FhirTranslatorUtils.getLastUpdated;
import static org.openmrs.module.fhir2.api.translators.impl.FhirTranslatorUtils.getVersionId;
import static org.openmrs.module.fhir2.api.util.GeneralUtils.replaceContents;

import javax.annotation.Nonnull;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.stream.Collectors;

import ca.uhn.fhir.rest.server.exceptions.UnprocessableEntityException;
import lombok.Getter;
import lombok.Setter;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.Medication;
import org.hl7.fhir.r4.model.StringType;
import org.openmrs.Concept;
import org.openmrs.Drug;
import org.openmrs.DrugIngredient;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.translators.ConceptTranslator;
import org.openmrs.module.fhir2.api.translators.MedicationTranslator;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class MedicationTranslatorImpl implements MedicationTranslator {
	
	public static final String DRUG_NAME_EXTENSION = "drugName";
	
	@Getter(PROTECTED)
	@Setter(value = PROTECTED, onMethod_ = @Autowired)
	private ConceptTranslator conceptTranslator;
	
	@Override
	public Medication toFhirResource(@Nonnull Drug drug) {
		if (drug == null) {
			return null;
		}
		
		Medication medication = new Medication();
		medication.setId(drug.getUuid());
		medication.setCode(conceptTranslator.toFhirResource(drug.getConcept()));
		medication.setForm(conceptTranslator.toFhirResource(drug.getDosageForm()));
		
		if (drug.getIngredients() != null) {
			for (DrugIngredient val : drug.getIngredients()) {
				// an ingredient is a record of its own, which a rule can refuse while allowing the drug. Left out
				// rather than marked withheld, since ingredients repeat
				if (FhirMaskingUtils.isRefused(val)) {
					continue;
				}
				
				Medication.MedicationIngredientComponent ingredient = new Medication.MedicationIngredientComponent();
				medication.addIngredient(ingredient.setItem(conceptTranslator.toFhirResource(val.getIngredient())));
			}
		}
		
		medication.getMeta().setLastUpdated(drug.getDateChanged());
		medication.setStatus(Medication.MedicationStatus.ACTIVE);
		
		addMedicineExtension(medication, DRUG_NAME_EXTENSION, drug.getName());
		
		if (drug.getMaximumDailyDose() != null) {
			addMedicineExtension(medication, "maximumDailyDose", drug.getMaximumDailyDose().toString());
		}
		
		if (drug.getMinimumDailyDose() != null) {
			addMedicineExtension(medication, "minimumDailyDose", drug.getMinimumDailyDose().toString());
		}
		
		if (drug.getStrength() != null) {
			addMedicineExtension(medication, "strength", drug.getStrength());
		}
		
		medication.getMeta().setLastUpdated(getLastUpdated(drug));
		medication.getMeta().setVersionId(getVersionId(drug));
		
		return medication;
	}
	
	@Override
	public Drug toOpenmrsType(@Nonnull Medication medication) {
		if (medication == null) {
			return null;
		}
		
		return toOpenmrsType(new Drug(), medication);
	}
	
	@Override
	public Drug toOpenmrsType(@Nonnull Drug existingDrug, @Nonnull Medication medication) {
		if (existingDrug == null || medication == null) {
			return null;
		}
		
		if (medication.hasId()) {
			existingDrug.setUuid(medication.getIdElement().getIdPart());
		}
		
		if (medication.hasCode()) {
			existingDrug.setConcept(conceptTranslator.toOpenmrsType(medication.getCode()));
		}
		
		if (medication.hasForm()) {
			existingDrug.setConcept(conceptTranslator.toOpenmrsType(medication.getForm()));
		}
		
		if (medication.hasIngredient()) {
			Collection<DrugIngredient> ingredients = new LinkedHashSet<>();
			for (Medication.MedicationIngredientComponent ingredient : medication.getIngredient()) {
				Concept ingredientConcept = conceptTranslator.toOpenmrsType(ingredient.getItemCodeableConcept());
				if (ingredientConcept == null) {
					throw new UnprocessableEntityException("Medication.ingredient item could not be mapped to a concept: "
					        + describeCodings(ingredient.getItemCodeableConcept()));
				}
				
				DrugIngredient omrsIngredient = new DrugIngredient();
				omrsIngredient.setDrug(existingDrug);
				omrsIngredient.setIngredient(ingredientConcept);
				ingredients.add(omrsIngredient);
			}
			if (existingDrug.getIngredients() == null) {
				existingDrug.setIngredients(ingredients);
			} else {
				replaceContents(existingDrug.getIngredients(), ingredients);
			}
		}
		
		getOpenmrsMedicineExtension(medication).ifPresent(ext -> ext.getExtension()
		        .forEach(e -> addMedicineComponent(existingDrug, e.getUrl(), ((StringType) e.getValue()).getValue())));
		
		return existingDrug;
	}
	
	private static String describeCodings(CodeableConcept codeableConcept) {
		if (codeableConcept == null || !codeableConcept.hasCoding()) {
			return "<no coding>";
		}
		
		return codeableConcept.getCoding().stream().map(c -> (c.hasSystem() ? c.getSystem() : "") + "|" + c.getCode())
		        .collect(Collectors.joining(", "));
	}
	
	public void addMedicineComponent(@Nonnull Drug drug, @Nonnull String url, @Nonnull String value) {
		if (value == null || url == null || !url.startsWith(FhirConstants.OPENMRS_FHIR_EXT_MEDICINE + "#")) {
			return;
		}
		
		String val = url.substring(url.lastIndexOf('#') + 1);
		
		switch (val) {
			case "maximumDailyDose":
				drug.setMaximumDailyDose(Double.valueOf(value));
				break;
			case "minimumDailyDose":
				drug.setMinimumDailyDose(Double.valueOf(value));
				break;
			case "strength":
				drug.setStrength(value);
				break;
			case DRUG_NAME_EXTENSION:
				drug.setName(value);
				break;
		}
	}
	
	private void addMedicineExtension(@Nonnull Medication medication, @Nonnull java.lang.String extensionProperty,
	        @Nonnull String value) {
		if (value == null) {
			return;
		}
		
		getOpenmrsMedicineExtension(medication)
		        .orElseGet(() -> medication.addExtension().setUrl(FhirConstants.OPENMRS_FHIR_EXT_MEDICINE))
		        .addExtension(FhirConstants.OPENMRS_FHIR_EXT_MEDICINE + "#" + extensionProperty, new StringType(value));
	}
	
	private Optional<Extension> getOpenmrsMedicineExtension(@Nonnull Medication medication) {
		return Optional.ofNullable(medication.getExtensionByUrl(FhirConstants.OPENMRS_FHIR_EXT_MEDICINE));
		
	}
	
}
