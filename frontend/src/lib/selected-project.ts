import { useSuspenseQuery } from "@tanstack/react-query"
import { useParams } from "@tanstack/react-router"
import { createIsomorphicFn } from "@tanstack/react-start"
import { getCookie } from "@tanstack/react-start/server"
import { useEffect } from "react"
import { findBySlug, resolveOrgSlug } from "./project-lookup"
import { orgsQuery } from "./queries/orgs"
import { useProject } from "./use-project"

const projectCookiePrefix = "prism-selected-project-"
const orgCookieName = "prism-selected-org"
const oneYearInSeconds = 60 * 60 * 24 * 365

function projectCookieName(orgSlug: string) {
	return projectCookiePrefix + orgSlug
}

const readCookieValue = createIsomorphicFn()
	.server((name: string) => getCookie(name) ?? null)
	.client((name: string) => {
		const prefix = `${name}=`
		const entry = document.cookie
			.split("; ")
			.find((part) => part.startsWith(prefix))
		return entry ? decodeURIComponent(entry.slice(prefix.length)) : null
	})

function writeCookieValue(name: string, value: string | null) {
	document.cookie =
		value === null
			? `${name}=; path=/; max-age=0; samesite=lax`
			: `${name}=${encodeURIComponent(value)}; path=/; max-age=${oneYearInSeconds}; samesite=lax`
}

/** Read from the request cookie on the server and from `document.cookie` in the browser, so both render the same project. */
export function readRememberedProject(orgSlug: string) {
	return readCookieValue(projectCookieName(orgSlug))
}

/** The last organisation visited, read the same way as the remembered project. */
export function readRememberedOrg() {
	return readCookieValue(orgCookieName)
}

/**
 * Resolves the organisation and project the user is working in: the ones in the URL,
 * or on pages without them (admin, account) the last ones visited, else the default
 * organisation. The remembered slugs live in cookies so the server renders the same
 * selection as the browser. A remembered slug that is no longer in the user's lists
 * is dropped.
 *
 * @return the org, its projects, and the active project and slugs (empty when none is selected)
 */
export function useSelectedProject() {
	const { orgSlug: routeOrgSlug = "", projectSlug: routeProjectSlug = "" } =
		useParams({ strict: false })
	const { data: allOrgs } = useSuspenseQuery(orgsQuery)
	const rememberedOrg = routeOrgSlug ? null : readRememberedOrg()
	const orgSlug = resolveOrgSlug(allOrgs, routeOrgSlug, rememberedOrg)
	const rememberedProject = orgSlug ? readRememberedProject(orgSlug) : null
	const lookupSlug = routeProjectSlug || rememberedProject || ""
	const { org, orgs, projects, project } = useProject(orgSlug, lookupSlug)

	useEffect(() => {
		if (routeOrgSlug) {
			if (org && readRememberedOrg() !== routeOrgSlug) {
				writeCookieValue(orgCookieName, routeOrgSlug)
			}
		} else if (rememberedOrg && !findBySlug(orgs, rememberedOrg)) {
			writeCookieValue(orgCookieName, null)
		}
	}, [routeOrgSlug, org, orgs, rememberedOrg])

	useEffect(() => {
		if (!orgSlug || !projects) {
			return
		}
		if (routeProjectSlug) {
			if (project && rememberedProject !== routeProjectSlug) {
				writeCookieValue(projectCookieName(orgSlug), routeProjectSlug)
			}
		} else if (rememberedProject && !project) {
			writeCookieValue(projectCookieName(orgSlug), null)
		}
	}, [orgSlug, projects, routeProjectSlug, rememberedProject, project])

	return {
		org,
		orgs,
		projects,
		project,
		orgSlug,
		routeProjectSlug,
		projectSlug: routeProjectSlug || (project ? lookupSlug : ""),
	}
}
