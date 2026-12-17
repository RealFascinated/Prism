export const MAX_EVENTS_PER_BATCH = 500
export const MAX_PROPERTIES_PER_EVENT = 64
export const MAX_NAME_LENGTH = 128
export const MAX_PROPERTY_KEY_LENGTH = 128
export const MAX_STRING_VALUE_LENGTH = 1024
export const PROPERTY_KEY_PATTERN = /^[A-Za-z_][A-Za-z0-9_]*$/
export const MAX_METRIC_LABELS = 16
export const MAX_LABEL_KEY_LENGTH = 128
export const MAX_LABEL_VALUE_LENGTH = 256
export const MAX_HISTOGRAM_BUCKETS = 512
export const MAX_METRIC_WINDOW_MS = 3_600_000
export const METRIC_NAME_PATTERN = /^[A-Za-z_][A-Za-z0-9_.]*$/
/** Label the server adds to the series it merges past its own limit; the client never sends it. */
export const OVERFLOW_LABEL_KEY = "__overflow__"
export const ACTOR_KIND_PATTERN = /^[a-z][a-z0-9_]{0,31}$/
export const MAX_ACTOR_ID_LENGTH = 1024
export const TRAITS_EVENT_NAME = "prism.actor_traits"
export const TRAIT_REVISION_KEY = "trait_revision"
/** Encoded size of one request body, in UTF-8 bytes. */
export const MAX_BATCH_BYTES = 1_048_576
