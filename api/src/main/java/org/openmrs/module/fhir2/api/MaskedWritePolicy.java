/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.api;

import org.openmrs.OpenmrsObject;
import org.openmrs.security.DomainObjectAuthorizationRule;

/**
 * Lets one association survive a write that would otherwise be refused for withholding it.
 * <p>
 * A client that reads a resource, changes a field and writes it back sends the withheld element
 * back with it, and a withheld element holds no uuid, so the inbound translator resolves it to null
 * and the association it stood for would be cleared. Refusing the write is the default, because it
 * cannot silently destroy anything. The cost is that a record is read-only to anyone who cannot see
 * all of it, which is the wrong trade for a record people have to keep editing.
 * <p>
 * This narrows that refusal to the field it is actually about. An implementation deploying a
 * {@link DomainObjectAuthorizationRule} that hides observations might well decide that an obs group
 * stays editable even when one member is hidden, while anything else refused still refuses the
 * write. Per field rather than per record type, because that is the granularity of what a write
 * clears, and a type-wide exception would wave through every other association on it as well.
 * <p>
 * Preservation needs no code: fhir2 copies the stored value back onto the named property after
 * translation and before validation. A policy only decides.
 * <p>
 * Registration is the same as for a rule: a Spring bean in a module, found through
 * {@code Context.getRegisteredComponents}. Any policy allowing a field is enough to preserve it, so
 * two policies cannot contradict each other into refusing something one of them permitted.
 * <p>
 * <strong>Only the properties fhir2 can address are offered.</strong> A refusal inside a collection
 * - a hidden provider among an encounter's participants - is never offered here and always refuses
 * the write, because restoring a collection wholesale would discard a change the caller did make to
 * it.
 * <p>
 * <strong>Preserving a field means its value stays in the database, not that it becomes
 * readable.</strong> The response is translated after the write like any other, so the field is
 * withheld from it again. A policy that allows a field is saying "leave this alone", never "show it
 * to them".
 */
public interface MaskedWritePolicy {
	
	/**
	 * @param record the stored record the write is about to be applied to
	 * @param property the name of one of its properties, pointing at something this user may not read
	 * @return true to let the write proceed with that property's stored value kept as it is
	 */
	boolean preservesField(OpenmrsObject record, String property);
}
