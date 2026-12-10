import { describe, expect, test } from "bun:test";
import { parametersFor, parseArguments } from "./arguments.ts";
import { QUICK, SCENARIOS, windowSeconds } from "./scenarios.ts";

const definition = (name: string) => SCENARIOS.find((candidate) => candidate.name === name)!;

describe("--quick", () => {
	test("selects one run, a short cooldown, the large project and the shortened ladder", () => {
		const given = parseArguments(["quick", "--quick", "--size", "all", "--label", "after"]);
		expect(given.runs).toBe(1);
		expect(given.cooldownSeconds).toBe(5);
		expect(given.sizes).toEqual(["large"]);
		expect(given.label).toBe("after");
		expect(given.extra).toEqual(QUICK.extra);
	});

	test("uses the quick window lengths and ramp, and explicit flags still win", () => {
		const given = parseArguments(["mixed", "--quick"]);
		const parameters = parametersFor(definition("mixed"), "medium", given);
		expect(parameters.durationSeconds).toBe(90);
		expect(parameters.rampSeconds).toBe(2);
		expect(windowSeconds(definition("ingest-batch"), parametersFor(definition("ingest-batch"), "large", given))).toBe(12);
		const overridden = parseArguments(["mixed", "--quick", "--duration", "30", "--runs", "2"]);
		expect(overridden.runs).toBe(2);
		expect(parametersFor(definition("mixed"), "medium", overridden).durationSeconds).toBe(30);
	});

	test("cannot be combined with --smoke", () => {
		expect(() => parseArguments(["quick", "--quick", "--smoke"])).toThrow("cannot be combined");
	});
});
