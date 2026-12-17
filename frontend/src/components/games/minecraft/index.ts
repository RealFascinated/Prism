import { Globe, Network, Server, Users } from "lucide-react"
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
])
