/** The built-in property holding the actor id; reading it needs an `actor_kind`. */
export const actorIdField = "actor_id"

/** Names that are always available as group-by and filter fields, next to event properties. */
export const builtInFields = [actorIdField, "event_name"] as const

export const keyPattern = /^[A-Za-z_][A-Za-z0-9_]*$/

export const maxKeyLength = 128
