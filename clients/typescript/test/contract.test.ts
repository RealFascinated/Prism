import { expect, test } from "bun:test"
import openapi from "../../../backend/openapi.json"
import type { IngestEvent, IngestRequest } from "../src/wire.ts"

const { IngestRequest, IngestEvent } = openapi.components.schemas

// Compile-time list of every wire field; the mapped type fails the typecheck when the type and this list drift.
const requestFields: Record<keyof IngestRequest, true> = { batch_id: true, sent_at: true, events: true }
const eventFields: Record<keyof IngestEvent, true> = {
	event_name: true,
	timestamp: true,
	value: true,
	actor_id: true,
	properties: true,
}

test("IngestRequest fields match the OpenAPI schema", () => {
	// api_key is for PUBLIC keys in the body; this client always uses the Authorization header.
	const specFields = Object.keys(IngestRequest.properties).filter((field) => field !== "api_key")
	expect(Object.keys(requestFields).sort()).toEqual(specFields.sort())
})

test("IngestEvent fields match the OpenAPI schema", () => {
	expect(Object.keys(eventFields).sort()).toEqual(Object.keys(IngestEvent.properties).sort())
})
