import countries from "@/lib/games/countries.geo.json"
import type { EntrantGroup } from "@/lib/queries/players/players"

/** A polygon ring or a polygon as GeoJSON lists them: [longitude, latitude] pairs. */
type Position = [number, number]

type CountryGeometry =
	| { type: "Polygon"; coordinates: Position[][] }
	| { type: "MultiPolygon"; coordinates: Position[][][] }

type CountryCollection = {
	features: {
		properties: { iso2: string; name: string }
		geometry: CountryGeometry
	}[]
}

/** The northernmost and southernmost latitudes the map draws; the rest of the world is cropped. */
const northLatitude = 84
const southLatitude = -56

/** The map's drawing area in SVG units: one unit per degree of longitude and of latitude. */
export const mapViewBox = `0 0 360 ${northLatitude - southLatitude}`

const shadeClassCount = 5

export type CountryShape = {
	code: string
	name: string
	path: string
}

/** Two-letter ISO 3166 alpha-2 codes, the only group values a country can join to. */
const countryCodePattern = /^[A-Z]{2}$/

/**
 * Projects a longitude and latitude onto the map's drawing area with an equirectangular projection.
 *
 * @param position the longitude and latitude, in degrees
 */
function projectPosition([longitude, latitude]: Position): string {
	const x = longitude + 180
	const y = northLatitude - latitude
	return `${x.toFixed(1)} ${y.toFixed(1)}`
}

/**
 * The SVG path of one polygon ring list. The first ring is the outline and the rest are holes,
 * which the path's even-odd fill rule cuts out.
 *
 * @param rings the rings of one polygon
 */
function polygonPath(rings: Position[][]): string {
	return rings
		.map((ring) => {
			const [first, ...rest] = ring
			return `M${projectPosition(first)}${rest.map((position) => `L${projectPosition(position)}`).join("")}Z`
		})
		.join("")
}

/**
 * The SVG path of a country's geometry: every polygon of a multi-part country.
 *
 * @param geometry the country's GeoJSON geometry
 */
function geometryPath(geometry: CountryGeometry): string {
	if (geometry.type === "Polygon") {
		return polygonPath(geometry.coordinates)
	}
	return geometry.coordinates.map(polygonPath).join("")
}

/** Every country outline, projected once when the module loads. */
export const countryShapes: readonly CountryShape[] = (
	countries as unknown as CountryCollection
).features.map((feature) => ({
	code: feature.properties.iso2,
	name: feature.properties.name,
	path: geometryPath(feature.geometry),
}))

/**
 * The new players per country code, read from the country groups of an acquisition answer. Only
 * real country codes join to the map: Unknown, Unattributed and Other stay in the table alone, and
 * a group without a count is left out rather than read as zero.
 *
 * @param groups the groups of a country acquisition answer
 */
export function countryValuesOf(
	groups: readonly EntrantGroup[]
): Map<string, number> {
	const values = new Map<string, number>()
	for (const group of groups) {
		if (countryCodePattern.test(group.group) && group.cohortSize !== null) {
			values.set(group.group, group.cohortSize)
		}
	}
	return values
}

/**
 * The colour class of a country's value on a linear scale from one player up to the largest
 * value. Classes split the whole-number range evenly, so a value's class is the same for any map
 * drawn with the same largest value.
 *
 * @param value the country's players; zero or less has no class
 * @param maximum the largest value on the map
 * @returns the class from 0 (lowest) to the top class, or null when the value has no class
 */
export function shadeOf(value: number, maximum: number): number | null {
	if (value <= 0 || maximum <= 0) {
		return null
	}
	const classCount = Math.min(shadeClassCount, Math.floor(maximum))
	const shade = Math.floor(((value - 1) * classCount) / maximum)
	return Math.min(classCount - 1, Math.max(0, shade))
}

export type ShadeRange = { lower: number; upper: number }

/**
 * The whole-number range of every colour class for a largest value, lowest class first. Ranges
 * are contiguous and cover 1 up to the largest value; a map with fewer players than classes has
 * one class per player.
 *
 * @param maximum the largest value on the map
 */
export function shadeRangesOf(maximum: number): ShadeRange[] {
	if (maximum <= 0) {
		return []
	}
	const classCount = Math.min(shadeClassCount, Math.floor(maximum))
	const lowerOf = (shade: number) =>
		shade === 0 ? 1 : Math.ceil((shade * maximum) / classCount) + 1
	return Array.from({ length: classCount }, (_, shade) => ({
		lower: lowerOf(shade),
		upper: shade === classCount - 1 ? maximum : lowerOf(shade + 1) - 1,
	}))
}
