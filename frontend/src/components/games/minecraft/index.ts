import { Globe, Network, Repeat, Server, Users, Vote } from "lucide-react"
import { registerPackPages } from "@/lib/pack-pages"

export { setServerLabels } from "./server-labels"

registerPackPages("minecraft", [
	{
		id: "network",
		label: "Network",
		icon: Network,
		to: "/$orgSlug/$projectSlug",
	},
	{
		id: "servers",
		label: "Servers",
		icon: Server,
		to: "/$orgSlug/$projectSlug/servers",
	},
	{
		id: "players",
		label: "Players",
		icon: Users,
		to: "/$orgSlug/$projectSlug/players",
	},
	{
		id: "domains",
		label: "Domains",
		icon: Globe,
		to: "/$orgSlug/$projectSlug/domains",
	},
	{
		id: "retention",
		label: "Retention",
		icon: Repeat,
		to: "/$orgSlug/$projectSlug/retention",
	},
	{
		id: "votes",
		label: "Votes",
		icon: Vote,
		to: "/$orgSlug/$projectSlug/votes",
	},
])
