import { ACTOR_KIND_PATTERN, MAX_ACTOR_ID_LENGTH } from "./limits.ts"

/**
 * The actor a point belongs to: the kind of actor the project has enabled and the actor's id within
 * that kind. Frozen once made. An invalid kind or id throws; it is never repaired or truncated,
 * because that would attribute the point to a different actor.
 */
export class Actor {
	readonly kind: string
	readonly id: string

	/**
	 * @param kind lowercase, starts with a letter, then letters, digits and underscores, at most 32 characters
	 * @param id not blank and at most 1024 characters; compared case-sensitively and sent exactly as given
	 * @throws TypeError when the kind or the id is not a string
	 * @throws RangeError when the kind does not match the pattern or the id is blank or too long
	 */
	constructor(kind: string, id: string) {
		if (typeof kind !== "string") {
			throw new TypeError("actor kind must be a string")
		}
		if (!ACTOR_KIND_PATTERN.test(kind)) {
			throw new RangeError(
				"actor kind must start with a lowercase letter and use lowercase letters, digits and underscores, at most 32 characters",
			)
		}
		if (typeof id !== "string") {
			throw new TypeError("actor id must be a string")
		}
		if (id.trim() === "") {
			throw new RangeError("actor id must not be blank")
		}
		if (id.length > MAX_ACTOR_ID_LENGTH) {
			throw new RangeError(`actor id must be at most ${MAX_ACTOR_ID_LENGTH} characters`)
		}
		this.kind = kind
		this.id = id
		Object.freeze(this)
	}
}
