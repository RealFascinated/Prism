import { ApiClient } from "./api-client.ts";
import { ADMIN, API_URL, ORG, PROJECT_SIZES, PUBLIC_KEY_ORIGIN, type ProjectSize } from "./config.ts";
import { readSeedFile, writeSeedFile, type SeedFile, type SeededProject } from "./seed-file.ts";

interface Org { id: string; slug: string }
interface Project { id: string; slug: string; retentionDays: number }
interface CreatedKey { key: string }

/** Creates the instance admin when setup is still open, then signs the client in. */
export async function signIn(client: ApiClient): Promise<void> {
	const status = await client.json<{ setupRequired: boolean }>("GET", "/api/v1/setup/status");
	if (status.setupRequired) {
		await client.json("POST", "/api/v1/setup", ADMIN);
	}
	await client.json("POST", "/api/v1/auth/login", { email: ADMIN.email, password: ADMIN.password });
}

/**
 * Ensures the bench org, its three projects and a SECRET and a PUBLIC key per project exist, and records them in the
 * seed file. Keys are only shown on creation, so a project keeps the keys already in the seed file.
 */
export async function provision(client: ApiClient): Promise<SeedFile> {
	const previous = readSeedFile();
	const orgs = await client.json<Org[]>("GET", "/api/v1/orgs");
	const org = orgs.find((candidate) => candidate.slug === ORG.slug) ?? await client.json<Org>("POST", "/api/v1/orgs", ORG);
	const existing = await client.json<Project[]>("GET", `/api/v1/orgs/${org.id}/projects`);
	const projects = {} as Record<ProjectSize, SeededProject>;
	for (const size of PROJECT_SIZES) {
		const slug = `bench-${size}`;
		const project = existing.find((candidate) => candidate.slug === slug)
			?? await client.json<Project>("POST", `/api/v1/orgs/${org.id}/projects`, { name: `Bench ${size}`, slug });
		const keptProject = previous?.projects[size];
		projects[size] = keptProject?.id === project.id ? keptProject : await createProjectKeys(client, project, slug);
	}
	const seed: SeedFile = { apiUrl: API_URL, admin: { email: ADMIN.email, password: ADMIN.password }, orgId: org.id, projects };
	writeSeedFile(seed);
	return seed;
}

async function createProjectKeys(client: ApiClient, project: Project, slug: string): Promise<SeededProject> {
	const keysPath = `/api/v1/projects/${project.id}/api-keys`;
	const secret = await client.json<CreatedKey>("POST", keysPath, { name: "bench-secret", kind: "SECRET" });
	const publicKey = await client.json<CreatedKey>("POST", keysPath,
		{ name: "bench-public", kind: "PUBLIC", allowedOrigins: [PUBLIC_KEY_ORIGIN] });
	return {
		id: project.id,
		slug,
		retentionDays: project.retentionDays,
		secretKey: secret.key,
		publicKey: publicKey.key,
		publicKeyOrigin: PUBLIC_KEY_ORIGIN,
	};
}
