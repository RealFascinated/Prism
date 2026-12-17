import { expect, test } from "bun:test"
import openapi from "../../../backend/openapi.json"
import type { IngestEvent, IngestRequest, IngestResponse } from "../src/wire.ts"

const { IngestRequest, IngestEvent, IngestResponse: IngestResponseSchema } = openapi.components.schemas

// Compile-time list of every wire field; the mapped type fails the typecheck when the type and this list drift.
const requestFields: Record<keyof IngestRequest, true> = { batch_id: true, sent_at: true, events: true, metrics: true }
// Hand-written until the server spec describes them; remove the entry once backend/openapi.json has `metrics`.
const notInSpecYet = new Set(["metrics"])
const eventFields: Record<keyof IngestEvent, true> = {
	event_name: true,
	timestamp: true,
	value: true,
	actor_kind: true,
	actor_id: true,
	properties: true,
	client_ip: true,
}

test("IngestRequest fields match the OpenAPI schema", () => {
	// api_key is for PUBLIC keys in the body; this client always uses the Authorization header.
	const specFields = Object.keys(IngestRequest.properties).filter((field) => field !== "api_key")
	const ownFields = Object.keys(requestFields).filter((field) => !notInSpecYet.has(field) || field in IngestRequest.properties)
	expect(ownFields.sort()).toEqual(specFields.sort())
})

test("IngestEvent fields match the OpenAPI schema", () => {
	expect(Object.keys(eventFields).sort()).toEqual(Object.keys(IngestEvent.properties).sort())
})

test("IngestResponse fields match the OpenAPI schema", () => {
	const responseFields: Record<keyof IngestResponse, true> = {
		accepted: true,
		rejected: true,
		accepted_metrics: true,
		overflowed_metrics: true,
		rejected_metrics: true,
	}
	expect(Object.keys(responseFields).sort()).toEqual(Object.keys(IngestResponseSchema.properties).sort())
})
