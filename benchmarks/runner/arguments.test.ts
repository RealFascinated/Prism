import { describe, expect, test } from "bun:test";
import { parametersFor, parseArguments } from "./arguments.ts";
import { QUICK, SCENARIOS } from "./scenarios.ts";

const definition = (name: string) => SCENARIOS.find((candidate) => candidate.name === name)!;

describe("--quick", () => {
	test("selects one run, a short cooldown, the large project and the shortened ladder", () => {
		const given = parseArguments(["quick", "--quick", "--size", "all", "--label", "after"]);
		expect(given.runs).toBe(QUICK.runs);
		expect(given.cooldownSeconds).toBe(QUICK.cooldownSeconds);
		expect(given.sizes).toEqual([QUICK.size]);
		expect(given.label).toBe("after");
		expect(given.extra).toEqual(QUICK.extra);
	});

	test("explicit --duration and --runs still win over quick", () => {
		const overridden = parseArguments(["mixed", "--quick", "--duration", "30", "--runs", "2"]);
		expect(overridden.runs).toBe(2);
		expect(parametersFor(definition("mixed"), "medium", overridden).durationSeconds).toBe(30);
	});

	test("cannot be combined with --smoke", () => {
		expect(() => parseArguments(["quick", "--quick", "--smoke"])).toThrow("cannot be combined");
	});
});
