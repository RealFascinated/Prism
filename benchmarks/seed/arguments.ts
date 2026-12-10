import { DEFAULT_ROWS, HUGE_ROWS, type ProjectSize } from "./config.ts";

export interface SeedArguments {
	rows: Record<ProjectSize, number>;
	reset: boolean;
}

/** Reads `--small|--medium|--large N`, `--huge` and `--reset`; N accepts k and M suffixes. */
export function parseArguments(argumentList: string[]): SeedArguments {
	const rows = { ...DEFAULT_ROWS };
	let reset = false;
	for (let index = 0; index < argumentList.length; index++) {
		const argument = argumentList[index];
		if (argument === "--small" || argument === "--medium" || argument === "--large") {
			rows[argument.slice(2) as ProjectSize] = parseRows(argumentList[++index] ?? "");
		} else if (argument === "--huge") {
			rows.large = HUGE_ROWS;
		} else if (argument === "--reset") {
			reset = true;
		} else {
			throw new Error(`unknown argument ${argument}`);
		}
	}
	return { rows, reset };
}

function parseRows(value: string): number {
	const match = /^(\d+(?:\.\d+)?)([kKmM]?)$/.exec(value);
	if (!match) {
		throw new Error(`bad row count: ${value}`);
	}
	const factors: Record<string, number> = { "": 1, k: 1_000, m: 1_000_000 };
	return Math.round(Number(match[1]) * factors[match[2].toLowerCase()]);
}
