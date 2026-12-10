import Anthropic from "@anthropic-ai/sdk";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { parseArgs } from "node:util";
import { PROMPTS } from "./prompts.ts";

const USAGE = `usage: ANTHROPIC_API_KEY=... bun eval.ts --url <base url> --token <prm_...> [options]
  --url <url>        Prism base URL, for example http://localhost:8080 (the MCP endpoint is <url>/api/mcp)
  --token <token>    access token with the dashboards:write scope (or set PRISM_TOKEN)
  --project <id>     project to build in; omit to let the model pick through list_projects
  --model <id>       Claude model (default claude-sonnet-5-5)
  --max-turns <n>    model turns per prompt (default 30)
  --only <n>         run only prompt number n (1-based)`;

const WRITE_TOOLS = new Set([
	"create_dashboard",
	"edit_dashboard",
	"update_dashboard",
	"restore_revision",
	"duplicate_dashboard",
]);

interface SavedDashboard {
	project: string;
	dashboard: string;
}

interface PromptResult {
	prompt: string;
	toolCalls: number;
	toolErrors: number;
	saved: SavedDashboard | undefined;
	valid: boolean;
	detail: string;
}

function fail(message: string): never {
	console.error(`${message}\n\n${USAGE}`);
	process.exit(2);
}

function textOf(content: unknown): string {
	if (!Array.isArray(content)) {
		return "";
	}
	return content
		.map((part: { type?: string; text?: string }) => (part.type === "text" ? (part.text ?? "") : ""))
		.join("");
}

async function callTool(client: Client, name: string, args: Record<string, unknown>) {
	const result = await client.callTool({ name, arguments: args });
	return { isError: result.isError === true, text: textOf(result.content) };
}

/** Reads the saved dashboard back and runs the server's own validation on it, independent of what the model claimed. */
async function verify(client: Client, saved: SavedDashboard): Promise<{ valid: boolean; detail: string }> {
	const read = await callTool(client, "get_dashboard", {
		project: saved.project,
		dashboard: saved.dashboard,
		includeDefinition: true,
	});
	if (read.isError) {
		return { valid: false, detail: `get_dashboard failed: ${read.text.slice(0, 200)}` };
	}
	const outline = JSON.parse(read.text) as { definition?: { panels?: unknown[] } };
	if (!outline.definition) {
		return { valid: false, detail: "get_dashboard returned no definition" };
	}
	const validation = await callTool(client, "validate_dashboard", {
		project: saved.project,
		definition: outline.definition,
	});
	if (validation.isError) {
		return { valid: false, detail: `validate_dashboard failed: ${validation.text.slice(0, 200)}` };
	}
	const parsed = JSON.parse(validation.text) as { valid: boolean; problems?: { path: string; problem: string }[] };
	if (!parsed.valid) {
		const first = parsed.problems?.[0];
		return { valid: false, detail: first ? `${first.path}: ${first.problem}` : "invalid" };
	}
	return { valid: true, detail: `${outline.definition.panels?.length ?? 0} panels` };
}

async function runPrompt(
	anthropic: Anthropic,
	client: Client,
	tools: Anthropic.Messages.Tool[],
	system: string,
	model: string,
	maxTurns: number,
	prompt: string,
): Promise<PromptResult> {
	const messages: Anthropic.Messages.MessageParam[] = [{ role: "user", content: prompt }];
	let toolCalls = 0;
	let toolErrors = 0;
	let saved: SavedDashboard | undefined;

	for (let turn = 0; turn < maxTurns; turn++) {
		const response = await anthropic.messages.create({
			model,
			max_tokens: 8192,
			system,
			tools,
			messages,
		});
		messages.push({ role: "assistant", content: response.content });
		const toolUses = response.content.filter(
			(block): block is Anthropic.Messages.ToolUseBlock => block.type === "tool_use",
		);
		if (toolUses.length === 0) {
			break;
		}
		const results: Anthropic.Messages.ToolResultBlockParam[] = [];
		for (const toolUse of toolUses) {
			const args = toolUse.input as Record<string, unknown>;
			const outcome = await callTool(client, toolUse.name, args);
			toolCalls++;
			if (outcome.isError) {
				toolErrors++;
			} else if (WRITE_TOOLS.has(toolUse.name) && args.dryRun !== true) {
				const written = JSON.parse(outcome.text) as { outline?: { id?: string } };
				if (written.outline?.id && typeof args.project === "string") {
					saved = { project: args.project, dashboard: written.outline.id };
				}
			}
			results.push({
				type: "tool_result",
				tool_use_id: toolUse.id,
				content: outcome.text,
				is_error: outcome.isError,
			});
		}
		messages.push({ role: "user", content: results });
	}

	if (!saved) {
		return { prompt, toolCalls, toolErrors, saved, valid: false, detail: "no dashboard was saved" };
	}
	const verdict = await verify(client, saved);
	return { prompt, toolCalls, toolErrors, saved, ...verdict };
}

async function main(): Promise<void> {
	const { values } = parseArgs({
		options: {
			url: { type: "string" },
			token: { type: "string" },
			project: { type: "string" },
			model: { type: "string", default: "claude-sonnet-5-5" },
			"max-turns": { type: "string", default: "30" },
			only: { type: "string" },
		},
	});
	const apiKey = process.env.ANTHROPIC_API_KEY;
	if (!apiKey) {
		fail("ANTHROPIC_API_KEY is not set");
	}
	const token = values.token ?? process.env.PRISM_TOKEN;
	if (!values.url || !token) {
		fail("--url and --token are required");
	}
	const maxTurns = Number(values["max-turns"]);
	const only = values.only === undefined ? undefined : Number(values.only);
	if (!Number.isInteger(maxTurns) || maxTurns < 1) {
		fail("--max-turns must be a positive integer");
	}
	if (only !== undefined && (!Number.isInteger(only) || only < 1 || only > PROMPTS.length)) {
		fail(`--only must be between 1 and ${PROMPTS.length}`);
	}

	const client = new Client({ name: "prism-mcp-eval", version: "1.0.0" });
	await client.connect(
		new StreamableHTTPClientTransport(new URL("/api/mcp", values.url), {
			requestInit: { headers: { Authorization: `Bearer ${token}` } },
		}),
	);
	const listed = await client.listTools();
	const tools: Anthropic.Messages.Tool[] = listed.tools.map((tool) => ({
		name: tool.name,
		description: tool.description ?? "",
		input_schema: tool.inputSchema as Anthropic.Messages.Tool.InputSchema,
	}));
	const instructions = client.getInstructions() ?? "";
	const projectLine = values.project ? ` Build in the project with id ${values.project}.` : "";
	const anthropic = new Anthropic({ apiKey });
	const results: PromptResult[] = [];

	for (const [index, prompt] of PROMPTS.entries()) {
		if (only !== undefined && only !== index + 1) {
			continue;
		}
		const system = `${instructions}\n\nGive the dashboard a unique name starting with "eval-${Date.now()}-${index + 1}".${projectLine}`;
		const result = await runPrompt(anthropic, client, tools, system, values.model, maxTurns, prompt);
		results.push(result);
		console.log(
			`${index + 1}. ${result.valid ? "valid  " : "INVALID"} ${String(result.toolCalls).padStart(3)} calls ${String(result.toolErrors).padStart(2)} errors  ${result.detail}`,
		);
	}
	await client.close();

	const valid = results.filter((result) => result.valid).length;
	const calls = results.reduce((sum, result) => sum + result.toolCalls, 0);
	console.log(
		`\nvalid dashboards: ${valid}/${results.length} (${((100 * valid) / results.length).toFixed(0)}%)` +
			`\ntool calls per dashboard: ${(calls / results.length).toFixed(1)}`,
	);
	console.log("Saved dashboards are named eval-<timestamp>-<n>; delete them in the app when done.");
}

await main();
