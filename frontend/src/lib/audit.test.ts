import { describe, expect, test } from "bun:test"
import {
	auditDetailEntries,
	auditPageSize,
	auditQueryParams,
	describeAuditEvent,
	type AuditEvent,
} from "./audit"

function event(action: string, detail?: unknown): AuditEvent {
	return { action, detail }
}

describe("describeAuditEvent", () => {
	test("describes a role change with both roles", () => {
		expect(
			describeAuditEvent(
				event("org.member_role_changed", {
					email: "a@example.com",
					previous_role: "MEMBER",
					role: "ADMIN",
				})
			)
		).toBe("Changed role of a@example.com from member to admin")
	})

	test("renders unknown actions as readable text", () => {
		expect(describeAuditEvent(event("billing.plan_changed"))).toBe(
			"Billing plan changed"
		)
	})
})

describe("auditDetailEntries", () => {
	test("labels known keys, skips non-plain values and returns nothing for a missing detail", () => {
		expect(
			auditDetailEntries({
				key_prefix: "pk_abc",
				extra: 3,
				nested: { a: 1 },
				empty: null,
			})
		).toEqual([
			{ key: "key_prefix", label: "Key prefix", value: "pk_abc" },
			{ key: "extra", label: "Extra", value: "3" },
		])
		expect(auditDetailEntries(undefined)).toEqual([])
		expect(auditDetailEntries(["x"])).toEqual([])
	})
})

describe("auditQueryParams", () => {
	const now = new Date("2026-01-31T12:00:00Z")

	test("resolves a relative range against now and passes the filters through", () => {
		const params = auditQueryParams(
			{
				action: "user.",
				range: { from: "now-1d", to: "now" },
			},
			now,
			"cursor-1"
		)
		expect(params).toMatchObject({
			action: "user.",
			from: "2026-01-30T12:00:00.000Z",
			to: "2026-01-31T12:00:00.000Z",
			cursor: "cursor-1",
			limit: auditPageSize,
		})
	})

	test("leaves the range open when it cannot be resolved", () => {
		const params = auditQueryParams(
			{ range: { from: "nonsense", to: "now" } },
			now,
			undefined
		)
		expect(params.from).toBeUndefined()
		expect(params.to).toBeUndefined()
	})
})
