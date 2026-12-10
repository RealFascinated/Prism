import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { BENCH_DIRECTORY, SEED_FILE, type ProjectSize } from "./config.ts";

export interface SeededProject {
	id: string;
	slug: string;
	retentionDays: number;
	secretKey: string;
	publicKey: string;
	publicKeyOrigin: string;
}

export interface SeedFile {
	apiUrl: string;
	admin: { email: string; password: string };
	orgId: string;
	projects: Record<ProjectSize, SeededProject>;
}

export function readSeedFile(): SeedFile | undefined {
	return existsSync(SEED_FILE) ? (JSON.parse(readFileSync(SEED_FILE, "utf8")) as SeedFile) : undefined;
}

/** Holds API keys, so it is readable by the owner only. */
export function writeSeedFile(seed: SeedFile): void {
	mkdirSync(BENCH_DIRECTORY, { recursive: true });
	writeFileSync(SEED_FILE, JSON.stringify(seed, null, 2), { mode: 0o600 });
}
