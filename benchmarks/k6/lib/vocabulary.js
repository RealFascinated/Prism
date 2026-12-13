/** Value sets that match what the seeder wrote, so filters and group-bys hit data that exists. */

const vocabulary = JSON.parse(open("../../seed/vocabulary.json"));

export const EVENT_NAMES = vocabulary.eventNames;
export const ENVIRONMENTS = vocabulary.environments;
export const REGIONS = vocabulary.regions;
export const PLATFORMS = vocabulary.platforms;
export const COUNTRIES = vocabulary.countries;
