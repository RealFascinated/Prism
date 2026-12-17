/**
 * Makes a UUIDv7 (RFC 9562): 48 bits of Unix milliseconds, then random bits, so ids made later sort later.
 * Uses only `crypto.getRandomValues`, which every runtime the client supports provides.
 */
export function uuidv7(now: number = Date.now()): string {
	const bytes = new Uint8Array(16)
	crypto.getRandomValues(bytes)
	let remaining = now
	for (let index = 5; index >= 0; index--) {
		bytes[index] = remaining % 256
		remaining = Math.floor(remaining / 256)
	}
	bytes[6] = (bytes[6]! & 0x0f) | 0x70
	bytes[8] = (bytes[8]! & 0x3f) | 0x80
	const hex = [...bytes].map((byte) => byte.toString(16).padStart(2, "0")).join("")
	return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
