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

import static lombok.AccessLevel.PROTECTED;

import javax.annotation.Nonnull;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.rest.api.Constants;
import ca.uhn.fhir.rest.api.PatchTypeEnum;
import ca.uhn.fhir.rest.api.server.RequestDetails;
import ca.uhn.fhir.rest.server.exceptions.ForbiddenOperationException;
import ca.uhn.fhir.rest.server.exceptions.InvalidRequestException;
import ca.uhn.fhir.rest.server.exceptions.ResourceGoneException;
import ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException;
import ca.uhn.fhir.rest.server.exceptions.UnprocessableEntityException;
import com.google.common.reflect.TypeToken;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.beanutils.PropertyUtils;
import org.hl7.fhir.instance.model.api.IAnyResource;
import org.hl7.fhir.r4.model.Base;
import org.openmrs.Auditable;
import org.openmrs.OpenmrsMetadata;
import org.openmrs.OpenmrsObject;
import org.openmrs.Retireable;
import org.openmrs.Voidable;
import org.openmrs.api.ValidationException;
import org.openmrs.api.context.Context;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirService;
import org.openmrs.module.fhir2.api.MaskedWritePolicy;
import org.openmrs.module.fhir2.api.dao.FhirDao;
import org.openmrs.module.fhir2.api.translators.OpenmrsFhirTranslator;
import org.openmrs.module.fhir2.api.translators.UpdatableOpenmrsTranslator;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils;
import org.openmrs.module.fhir2.api.util.FhirMaskingUtils.MaskKind;
import org.openmrs.module.fhir2.api.util.FhirUtils;
import org.openmrs.module.fhir2.api.util.JsonPatchUtils;
import org.openmrs.module.fhir2.api.util.XmlPatchUtils;
import org.openmrs.security.Authorize;
import org.openmrs.validator.ValidateUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

@SuppressWarnings("UnstableApiUsage")
public abstract class BaseFhirService<T extends IAnyResource, U extends OpenmrsObject & Auditable> implements FhirService<T> {
	
	protected final Logger log = LoggerFactory.getLogger(getClass());
	
	protected final Class<? super T> resourceClass;
	
	private boolean handlesOpenmrsMetadata;
	
	@Getter(PROTECTED)
	@Setter(value = PROTECTED, onMethod_ = @__({ @Autowired, @Qualifier("fhirR4") }))
	private FhirContext fhirContext;
	
	protected BaseFhirService() {
		// @formatter:off
		TypeToken<T> resourceTypeToken = new TypeToken<T>(getClass()) {};
		// @formatter:on
		
		this.resourceClass = resourceTypeToken.getRawType();
		TypeToken<U> openmrsTypeToken = new TypeToken<U>(getClass()) {};
		handlesOpenmrsMetadata = OpenmrsMetadata.class.isAssignableFrom(openmrsTypeToken.getRawType());
	}
	
	@Override
	public T get(@Nonnull String uuid) {
		if (uuid == null) {
			throw new InvalidRequestException("Uuid cannot be null.");
		}
		
		U openmrsObj = getDao().get(uuid);
		
		if (openmrsObj == null) {
			throw resourceNotFound(uuid);
		} else if (isVoided(openmrsObj) || isRetired(openmrsObj)) {
			throw new ResourceGoneException(
			        "Resource of type " + resourceClass.getSimpleName() + " with ID " + uuid + " is gone/deleted");
		}
		
		requireNotRefused(openmrsObj, uuid);
		
		return getTranslator().toFhirResource(openmrsObj);
	}
	
	/**
	 * Also the path _include takes, so a refused resource is left out of the included set rather than
	 * refused the whole request: the entries the caller did ask for are theirs to read.
	 */
	@Override
	public List<T> get(@Nonnull Collection<String> uuids) {
		OpenmrsFhirTranslator<U, T> translator = getTranslator();
		return getDao().get(uuids).stream().filter(openmrsObj -> !FhirMaskingUtils.isRefused(openmrsObj))
		        .map(translator::toFhirResource).collect(Collectors.toList());
	}
	
	@Override
	public T create(@Nonnull T newResource) {
		if (newResource == null) {
			throw new InvalidRequestException("A resource of type " + resourceClass.getSimpleName() + " must be supplied");
		}
		
		U openmrsObj = getTranslator().toOpenmrsType(newResource);
		
		validateObject(openmrsObj);
		
		if (openmrsObj.getUuid() == null) {
			openmrsObj.setUuid(FhirUtils.newUuid());
		}
		
		return getTranslator().toFhirResource(getDao().createOrUpdate(openmrsObj));
	}
	
	@Override
	@SuppressWarnings("unchecked")
	public T update(@Nonnull String uuid, @Nonnull T updatedResource) {
		return update(uuid, updatedResource, null, false);
	}
	
	@Override
	public T update(@Nonnull String uuid, @Nonnull T updatedResource, RequestDetails requestDetails,
	        boolean createIfNotExists) {
		if (uuid == null) {
			throw new InvalidRequestException("Uuid cannot be null.");
		}
		
		if (updatedResource == null) {
			throw new InvalidRequestException("Resource cannot be null.");
		}
		
		if (updatedResource.getId() == null) {
			throw new InvalidRequestException(
			        String.format("%s resource is missing id.", updatedResource.getClass().getSimpleName()));
		}
		
		if (!updatedResource.getIdElement().getIdPart().equals(uuid)) {
			throw new InvalidRequestException(
			        String.format("%s id does not match resource id.", updatedResource.getClass().getSimpleName()));
		}
		
		U existingObject = getDao().get(uuid);
		
		// Ahead of the create-if-not-exists branch below, so a refused record is never mistaken for an
		// absent one: writing to it would blank a record the user is not allowed to see the contents of.
		requireNotRefused(existingObject, uuid);
		
		requireWritableWithMaskedContent(existingObject, uuid);
		
		if (existingObject == null) {
			if (!handlesOpenmrsMetadata || !createIfNotExists) {
				throw resourceNotFound(uuid);
			}
			
			//We need to communicate to the resource provider whether this operation resulted in a creation or an
			//update but the return type provides no way, so we use the user data map on the request details object
			//for this purpose as the recommended way, please refer to the javadocs of RequestDetails.getUserData().
			requestDetails.getUserData().put(FhirConstants.USER_DATA_KEY_OUTCOME_CREATED, true);
		}
		
		return applyUpdate(existingObject, updatedResource);
	}
	
	@Override
	public T patch(@Nonnull String uuid, @Nonnull PatchTypeEnum patchType, @Nonnull String body,
	        RequestDetails requestDetails) {
		if (uuid == null) {
			throw new InvalidRequestException("id cannot be null");
		}
		
		U existingObject = getDao().get(uuid);
		
		if (existingObject == null) {
			throw resourceNotFound(uuid);
		}
		
		requireNotRefused(existingObject, uuid);
		
		requireWritableWithMaskedContent(existingObject, uuid);
		
		OpenmrsFhirTranslator<U, T> translator = getTranslator();
		
		T existingFhirObject = translator.toFhirResource(existingObject);
		T updatedFhirObject = null;
		
		switch (patchType) {
			case JSON_PATCH:
				if (isJsonMergePatch(requestDetails)) {
					updatedFhirObject = JsonPatchUtils.applyJsonMergePatch(fhirContext, existingFhirObject, body);
				} else {
					updatedFhirObject = JsonPatchUtils.applyJsonPatch(fhirContext, existingFhirObject, body);
				}
				break;
			case XML_PATCH:
				updatedFhirObject = XmlPatchUtils.applyXmlPatch(fhirContext, existingFhirObject, body);
				break;
		}
		
		return applyUpdate(existingObject, updatedFhirObject);
	}
	
	@Override
	public void delete(@Nonnull String uuid) {
		if (uuid == null) {
			throw new InvalidRequestException("Uuid cannot be null.");
		}
		
		// Read first, only to ask the rules. getDao().delete(uuid) returns what it voided, which is too
		// late to refuse: by then the record is already gone. The cost is one extra select per delete, and
		// there is no way to skip it when no rule is registered, because whether a rule exists is not a
		// question a module can ask - see FhirMaskingUtils.
		requireNotRefused(getDao().get(uuid), uuid);
		
		U openmrsObj = getDao().delete(uuid);
		
		if (openmrsObj == null) {
			throw resourceNotFound(uuid);
		}
	}
	
	/**
	 * Deliberately still the only {@code applyUpdate}, with no overload taking the preserved snapshot:
	 * {@code FhirObservationServiceImpl} and {@code FhirImmunizationServiceImpl} override this
	 * signature, and a second one called from {@code update} would silently stop their overrides from
	 * running.
	 * <p>
	 * An override that wants {@link MaskedWritePolicy} support has to call
	 * {@link #captureMaskedFields(OpenmrsObject)} and {@link #restoreMaskedFields(OpenmrsObject, Map)}
	 * itself, around its own translation. One that does not still gets the refusal, which is applied in
	 * {@code update} and {@code patch} before this is ever reached.
	 */
	protected T applyUpdate(U existingObject, T updatedResource) {
		OpenmrsFhirTranslator<U, T> translator = getTranslator();
		
		Map<String, Object> preserved = captureMaskedFields(existingObject);
		
		U updatedObject;
		if (translator instanceof UpdatableOpenmrsTranslator && existingObject != null) {
			UpdatableOpenmrsTranslator<U, T> updatableOpenmrsTranslator = (UpdatableOpenmrsTranslator<U, T>) translator;
			updatedObject = updatableOpenmrsTranslator.toOpenmrsType(existingObject, updatedResource);
		} else {
			updatedObject = translator.toOpenmrsType(updatedResource);
		}
		
		restoreMaskedFields(updatedObject, preserved);
		
		validateObject(updatedObject);
		
		return translator.toFhirResource(getDao().createOrUpdate(updatedObject));
	}
	
	/**
	 * The stored values of the withheld associations a {@link MaskedWritePolicy} allows to be kept,
	 * read before translation because an {@link UpdatableOpenmrsTranslator} merges onto the stored
	 * object in place and the old values are gone from it afterwards.
	 * <p>
	 * Empty on the ordinary path: nothing is read unless {@link Authorize#hasRules()} and the record's
	 * own representation turn out to withhold a whole element.
	 *
	 * @return property name to stored value, empty when there is nothing to keep
	 */
	protected Map<String, Object> captureMaskedFields(U existingObject) {
		if (existingObject == null || !FhirMaskingUtils.rulesCanApply() || FhirMaskingUtils
		        .maskKind((Base) getTranslator().toFhirResource(existingObject)) != MaskKind.WITHHELD_ELEMENT) {
			return Collections.emptyMap();
		}
		
		Map<String, Object> preserved = new LinkedHashMap<>();
		FhirMaskingUtils.refusedFields(existingObject).getFields().forEach((property, value) -> {
			if (preservesField(existingObject, property)) {
				preserved.put(property, value);
			}
		});
		
		return preserved;
	}
	
	/**
	 * Puts the stored values back, after translation and before validation, so a write neither clears a
	 * withheld association nor reports it: the response is translated afterwards like any other, which
	 * withholds it again.
	 */
	protected void restoreMaskedFields(U object, Map<String, Object> preserved) {
		if (object == null || preserved == null || preserved.isEmpty()) {
			return;
		}
		
		preserved.forEach((property, value) -> {
			try {
				PropertyUtils.setProperty(object, property, value);
			} catch (Exception e) {
				// a policy allowed this field, so failing to put it back would clear it after all - the one
				// outcome the refusal exists to prevent
				throw new UnprocessableEntityException("Could not keep the withheld " + property + " of "
				        + resourceClass.getSimpleName() + " while updating it", e);
			}
		});
	}
	
	/** Whether any registered policy allows this withheld association to be kept. */
	protected boolean preservesField(U record, String property) {
		for (MaskedWritePolicy policy : Context.getRegisteredComponents(MaskedWritePolicy.class)) {
			if (policy.preservesField(record, property)) {
				return true;
			}
		}
		
		return false;
	}
	
	/**
	 * Overridden by subclasses to return the appropriate {@link FhirDao} object for the OpenMRS object
	 * serviced by this class
	 *
	 * @return a {@link FhirDao}
	 */
	protected abstract FhirDao<U> getDao();
	
	/**
	 * Overridden by subclasses to return the appropriate {@link OpenmrsFhirTranslator} to convert
	 * between FHIR resources and OpenMRS objects for this class
	 *
	 * @return a {@link OpenmrsFhirTranslator}
	 */
	protected abstract OpenmrsFhirTranslator<U, T> getTranslator();
	
	/**
	 * Determines whether the object is voided
	 *
	 * @param object an object implementing the Voidable interface
	 * @return true if the object is voided, false otherwise
	 */
	protected boolean isVoided(U object) {
		return object instanceof Voidable && ((Voidable) object).getVoided();
	}
	
	/**
	 * Determines whether the object is retired
	 *
	 * @param object an object implementing the Retireable interface
	 * @return true if the object is retired, false otherwise
	 */
	protected boolean isRetired(U object) {
		return object instanceof Retireable && ((Retireable) object).getRetired();
	}
	
	/**
	 * Run before creates or updates to validate that the object meets OpenMRS's business rules and
	 * attempts to provide an appropriate error when it cannot
	 *
	 * @param object the object to validate
	 */
	protected void validateObject(U object) {
		// TODO Improve these messages
		try {
			ValidateUtil.validate(object);
		} catch (ValidationException e) {
			log.error("Error occurred while validating {} object", resourceClass.getSimpleName(), e);
			throw new UnprocessableEntityException(e.getMessage(), e);
		}
	}
	
	/**
	 * checks the Content-Type header of the request to determine if it corresponds to a merge json
	 * patch
	 */
	protected Boolean isJsonMergePatch(RequestDetails requestDetails) {
		String contentType = requestDetails.getHeader(Constants.HEADER_CONTENT_TYPE);
		return contentType != null && contentType.equalsIgnoreCase("application/merge-patch+json");
	}
	
	/**
	 * Refuses the operation when a {@link org.openmrs.security.DomainObjectAuthorizationRule} refuses
	 * {@code object}, whether it is being read or written.
	 * <p>
	 * A write is guarded as well as a read because the alternative is worse than disclosure: a user who
	 * cannot be shown a record could otherwise overwrite or void it, blanking contents they were never
	 * allowed to see. Nothing here tries to decide whether a rule that withholds a record also means to
	 * forbid writing to it - a rule says only that this user may not have this record, and the safe
	 * reading of that for a write is the same refusal.
	 * <p>
	 * Reports the same {@link ResourceNotFoundException} a uuid nobody has would get. A distinct status
	 * or a different message would confirm that the record exists, which is most of what masking it was
	 * for.
	 *
	 * @param object the record the operation is about, may be null when there is none
	 * @param uuid the uuid the caller asked for, for the message
	 */
	protected void requireNotRefused(U object, String uuid) {
		if (object != null && FhirMaskingUtils.isRefused(object)) {
			throw resourceNotFound(uuid);
		}
	}
	
	/**
	 * Refuses a write to a record this user was shown with something withheld, unless a
	 * {@link MaskedWriteHandler} claims the type and can keep what was withheld.
	 * <p>
	 * The client is not at fault: it read the resource, changed a field and sent it back, mask and all.
	 * But a mask holds no uuid, so every inbound reference translator resolves it to null and the write
	 * would clear the association it stood for - loudly where the column is not nullable, silently
	 * where it is, which is the common case and the dangerous one.
	 * <p>
	 * Decided from the server's own translation of the stored record, never from the payload. A client
	 * that strips the extension would otherwise be told there is nothing hidden, and the write would go
	 * through exactly as before.
	 * <p>
	 * {@link ForbiddenOperationException} rather than the 404 a refused record itself gets: this user
	 * has already been shown this resource, so there is nothing left to conceal by pretending it is
	 * absent, and a reader needs to be able to tell "you may not write this" from "there is no such
	 * record". A withheld <em>display</em> does not refuse anything. The element it sits on still holds
	 * its own value, so the inbound translator resolves it to the record it always did and nothing is
	 * lost - which is why the kind of withholding is distinguished rather than merely detected.
	 *
	 * @param existingObject the stored record, may be null when there is none
	 * @param uuid the uuid the caller asked for, for the message
	 */
	protected void requireWritableWithMaskedContent(U existingObject, String uuid) {
		// also what keeps the translation below off the path of a write with nobody to judge by, which is
		// every write in a unit test of this module or of one depending on it
		if (existingObject == null || !FhirMaskingUtils.rulesCanApply()) {
			return;
		}
		
		if (FhirMaskingUtils.maskKind((Base) getTranslator().toFhirResource(existingObject)) != MaskKind.WITHHELD_ELEMENT) {
			return;
		}
		
		FhirMaskingUtils.RefusedFields refused = FhirMaskingUtils.refusedFields(existingObject);
		
		if (refused.isEmpty()) {
			// Something in the representation is withheld, but no association on this record accounts for
			// it - a refused record further away than this scan reaches, a provider behind an encounter's
			// participant among them. There is no field to offer a policy and no value to put back, so the
			// write is refused: this is the case where guessing has a data-loss failure mode.
			throw new ForbiddenOperationException("Resource of type " + resourceClass.getSimpleName() + " with ID " + uuid
			        + " cannot be updated, because part of it is withheld from the current user and writing it back "
			        + "would clear what was withheld");
		}
		
		Set<String> blocking = new LinkedHashSet<>(refused.getUnaddressable());
		refused.getFields().keySet().stream().filter(property -> !preservesField(existingObject, property))
		        .forEach(blocking::add);
		
		if (!blocking.isEmpty()) {
			throw new ForbiddenOperationException("Resource of type " + resourceClass.getSimpleName() + " with ID " + uuid
			        + " cannot be updated, because " + String.join(", ", blocking)
			        + " is withheld from the current user and writing it back would clear it");
		}
	}
	
	protected ResourceNotFoundException resourceNotFound(String uuid) {
		return new ResourceNotFoundException(
		        "Resource of type " + resourceClass.getSimpleName() + " with ID " + uuid + " is not known");
	}
	
}
