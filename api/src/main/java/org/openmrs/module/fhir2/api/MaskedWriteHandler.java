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
 * Lets one record type survive being written back after it was read with something withheld,
 * instead of the write being refused.
 * <p>
 * A client that reads a resource, changes a field and writes it back sends the mask back with it,
 * and a mask holds no uuid, so the inbound translator resolves it to null and the association it
 * stood for would be cleared. Refusing the write is the default for every type, because it cannot
 * silently destroy anything. The cost is that a record is read-only to anyone who cannot see all of
 * it - which is the wrong trade for a record people have to keep editing, an observation group with
 * one withheld member among them.
 * <p>
 * An implementation deploying a {@link DomainObjectAuthorizationRule} can contribute a handler per
 * type it wants editable anyway. Registration is the same as for a rule: a Spring bean in a module,
 * found through {@code Context.getRegisteredComponents}. One handler per type; the first found
 * wins.
 * <p>
 * Why two phases rather than one: an {@code UpdatableOpenmrsTranslator} merges onto the stored
 * object in place, so by the time the translated result exists the old values are already gone from
 * it. {@link #capture} therefore runs first, on the stored record, and has to copy out what it
 * needs rather than hold a reference into the object being mutated.
 * <p>
 * <strong>A handler is trusted with values its caller may not read.</strong> It is handed the
 * stored record, withheld content included. Put back only what was withheld and is unchanged; never
 * copy a withheld value anywhere a response could reach, or writing a record back and reading it
 * again becomes a way to extract what masking hid.
 *
 * @param <T> the record type this handler preserves
 */
public interface MaskedWriteHandler<T extends OpenmrsObject> {
	
	/**
	 * @return the type this handler preserves; a record is matched to a handler by
	 *         {@code Class#isInstance}
	 */
	Class<T> getTargetType();
	
	/**
	 * Copies out whatever the current user was not shown, before the incoming resource is translated
	 * over the stored one.
	 *
	 * @param existingObject the stored record, as it is now
	 * @return an opaque snapshot handed back to {@link #restore}, or null if there is nothing to keep
	 */
	Object capture(T existingObject);
	
	/**
	 * Puts the snapshot back, after translation and before validation and save, so the write neither
	 * clears what was withheld nor reports it.
	 *
	 * @param object the translated record about to be saved
	 * @param captured whatever {@link #capture} returned
	 */
	void restore(T object, Object captured);
}
