import { describe, expect, test } from "bun:test"
import { isNewProject } from "@/lib/queries/workspace/project-onboarding"

describe("isNewProject", () => {
	test.each([
		{
			name: "still loading",
			answers: { eventNames: undefined, metrics: [], recentEventCount: 0 },
			expected: false,
		},
		{
			name: "only metrics",
			answers: {
				eventNames: [],
				metrics: [{ name: "http.requests" }],
				recentEventCount: 0,
			},
			expected: false,
		},
		{
			name: "regression: a first event the event names do not list yet",
			answers: { eventNames: [], metrics: [], recentEventCount: 1 },
			expected: false,
		},
		{
			name: "events older than the recent window",
			answers: {
				eventNames: [{ name: "page_view" }],
				metrics: [],
				recentEventCount: 0,
			},
			expected: false,
		},
		{
			name: "nothing received",
			answers: { eventNames: [], metrics: [], recentEventCount: 0 },
			expected: true,
		},
	])("$name", ({ answers, expected }) => {
		expect(isNewProject(answers)).toBe(expected)
	})
})
