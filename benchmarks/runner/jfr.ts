import { existsSync, readFileSync } from "node:fs";
import { BACKEND_PID_FILE } from "./config.ts";

const RECORDING_NAME = "bench";

async function jcmd(...args: string[]): Promise<void> {
	const pid = readFileSync(BACKEND_PID_FILE, "utf8").trim();
	const process = Bun.spawn(["jcmd", pid, ...args], { stdout: "pipe", stderr: "pipe" });
	const [output, errors, exitCode] = await Promise.all([
		new Response(process.stdout).text(),
		new Response(process.stderr).text(),
		process.exited,
	]);
	if (exitCode !== 0) {
		throw new Error(`jcmd ${args.join(" ")} failed: ${(errors || output).trim()}`);
	}
}

/** Starts a JFR recording with the `profile` settings in the running backend. */
export async function startRecording(): Promise<void> {
	await jcmd("JFR.start", `name=${RECORDING_NAME}`, "settings=profile");
}

/** Dumps the recording to `file`, then stops it; the JVM writes the file itself, so the path must be absolute. */
export async function stopRecording(file: string): Promise<void> {
	await jcmd("JFR.dump", `name=${RECORDING_NAME}`, `filename=${file}`);
	await jcmd("JFR.stop", `name=${RECORDING_NAME}`);
	if (!existsSync(file)) {
		throw new Error(`JFR dump was not written to ${file}`);
	}
}
