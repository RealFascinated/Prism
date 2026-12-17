import { Actor } from "./actor.ts"
import {
	MAX_NAME_LENGTH,
	MAX_PROPERTIES_PER_EVENT,
	MAX_PROPERTY_KEY_LENGTH,
	MAX_STRING_VALUE_LENGTH,
	PROPERTY_KEY_PATTERN,
} from "./limits.ts"

export type PropertyValue = string | number | boolean

/**
 * One data point to record, such as a measurement or something that happened.
 *
 * Property keys use letters, digits and underscores and do not start with a digit. Property
 * values are strings (up to 1024 characters), finite numbers or booleans, at most 64 per point.
 */
export interface Point {
	/** What the point is about, for example `page_view`. Not blank, at most 128 characters. */
	name: string
	value?: number
	properties?: Record<string, PropertyValue>
	/** The actor the point belongs to; leave it out for an unattributed point. */
	actor?: Actor
}

/**
 * Checks a point against the ingest limits so a bad point fails at the call site instead of
 * being rejected later in the background.
 *
 * @throws TypeError when a field has the wrong type
 * @throws RangeError when a value breaks a length or count limit
 */
export function validatePoint(point: Point): void {
	if (typeof point !== "object" || point === null) {
		throw new TypeError("point must be an object")
	}
	validateName(point.name)
	if (point.value !== undefined && !Number.isFinite(point.value)) {
		throw new TypeError("value must be a finite number")
	}
	if (point.actor !== undefined) {
		copyActor(point.actor)
	}
	if (point.properties !== undefined) {
		validateProperties(point.properties)
	}
}

/**
 * Checks an actor and returns an independent frozen copy, so a later change to the caller's object
 * cannot change which actor a queued point belongs to.
 *
 * @throws TypeError when the value is not an actor-shaped object or a part has the wrong type
 * @throws RangeError when the kind or the id breaks the rules of `Actor`
 */
export function copyActor(actor: unknown): Actor {
	if (typeof actor !== "object" || actor === null) {
		throw new TypeError("actor must be an Actor")
	}
	const { kind, id } = actor as Actor
	return new Actor(kind, id)
}

function validateName(name: unknown): asserts name is string {
	if (typeof name !== "string" || name.trim() === "") {
		throw new TypeError("name must be a non-blank string")
	}
	if (name.length > MAX_NAME_LENGTH) {
		throw new RangeError(`name must be at most ${MAX_NAME_LENGTH} characters`)
	}
}

/**
 * Makes a point that always passes `validatePoint`, for content you do not control. Over-long
 * property strings are cut to the limit and everything else invalid in the properties is dropped.
 * The actor is never repaired: an invalid actor throws, because a cut or dropped id would count the
 * point against a different actor. Specifically:
 * - a non-finite `value` is dropped
 * - `properties` that is not a flat object is dropped as a whole
 * - a property with an invalid key or a value that is not a string, finite number or boolean is
 *   dropped; string values over 1024 characters are truncated
 * - properties beyond the first 64 valid ones (in insertion order) are dropped
 *
 * @throws TypeError when the point is not an object, the name is not a string or the actor is malformed
 * @throws RangeError when the name is blank or longer than 128 characters, or the actor breaks its limits
 */
export function lenientPoint(point: Point): Point {
	if (typeof point !== "object" || point === null) {
		throw new TypeError("point must be an object")
	}
	validateName(point.name)
	const result: Point = { name: point.name }
	if (typeof point.value === "number" && Number.isFinite(point.value)) {
		result.value = point.value
	}
	if (point.actor !== undefined) {
		result.actor = copyActor(point.actor)
	}
	const { properties } = point
	if (typeof properties === "object" && properties !== null && !Array.isArray(properties)) {
		const kept: Record<string, PropertyValue> = {}
		let count = 0
		for (const [key, propertyValue] of Object.entries(properties)) {
			if (count >= MAX_PROPERTIES_PER_EVENT) {
				break
			}
			if (key.length > MAX_PROPERTY_KEY_LENGTH || !PROPERTY_KEY_PATTERN.test(key)) {
				continue
			}
			if (typeof propertyValue === "string") {
				kept[key] = propertyValue.slice(0, MAX_STRING_VALUE_LENGTH)
			} else if (
				(typeof propertyValue === "number" && Number.isFinite(propertyValue)) ||
				typeof propertyValue === "boolean"
			) {
				kept[key] = propertyValue
			} else {
				continue
			}
			count++
		}
		result.properties = kept
	}
	return result
}

/**
 * Combines default and point properties; a point key wins over a default key.
 *
 * @param lenient when the result would exceed the limit, drop default entries (never point
 * entries) instead of returning `null`
 * @return the merged properties, or `null` when there are too many and `lenient` is false
 */
export function mergeProperties(
	defaults: Record<string, PropertyValue>,
	own: Record<string, PropertyValue> | undefined,
	lenient: boolean,
): Record<string, PropertyValue> | null {
	const merged = { ...defaults, ...own }
	if (Object.keys(merged).length <= MAX_PROPERTIES_PER_EVENT) {
		return merged
	}
	if (!lenient) {
		return null
	}
	const trimmed: Record<string, PropertyValue> = { ...own }
	let room = MAX_PROPERTIES_PER_EVENT - Object.keys(trimmed).length
	for (const [key, propertyValue] of Object.entries(defaults)) {
		if (room <= 0) {
			break
		}
		if (!(key in trimmed)) {
			trimmed[key] = propertyValue
			room--
		}
	}
	return trimmed
}

/**
 * Checks default properties once at construction.
 *
 * @throws TypeError when the value is not a flat object or a value has the wrong type
 * @throws RangeError when a key or value breaks a limit
 */
export function validateProperties(properties: Record<string, PropertyValue>): void {
	if (typeof properties !== "object" || properties === null || Array.isArray(properties)) {
		throw new TypeError("properties must be a flat object")
	}
	const entries = Object.entries(properties)
	if (entries.length > MAX_PROPERTIES_PER_EVENT) {
		throw new RangeError(`a point can have at most ${MAX_PROPERTIES_PER_EVENT} properties`)
	}
	for (const [key, propertyValue] of entries) {
		if (key.length > MAX_PROPERTY_KEY_LENGTH || !PROPERTY_KEY_PATTERN.test(key)) {
			throw new RangeError(
				`invalid property key '${key}': use letters, digits and underscores, not starting with a digit, at most ${MAX_PROPERTY_KEY_LENGTH} characters`,
			)
		}
		if (typeof propertyValue === "string") {
			if (propertyValue.length > MAX_STRING_VALUE_LENGTH) {
				throw new RangeError(`property '${key}' is longer than ${MAX_STRING_VALUE_LENGTH} characters`)
			}
		} else if (typeof propertyValue === "number") {
			if (!Number.isFinite(propertyValue)) {
				throw new TypeError(`property '${key}' must be a finite number`)
			}
		} else if (typeof propertyValue !== "boolean") {
			throw new TypeError(`property '${key}' must be a string, number or boolean`)
		}
	}
}
