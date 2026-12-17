import { Globe, Server, Users } from "lucide-react"
import { registerPackPages } from "@/lib/pack-pages"
import { DomainsPage } from "./domains-page"
import { PlayersPage } from "./players-page"
import { ServersPage } from "./servers-page"

export { setServerLabels } from "./server-labels"

registerPackPages("minecraft", [
	{ id: "servers", label: "Servers", icon: Server, component: ServersPage },
	{ id: "players", label: "Players", icon: Users, component: PlayersPage },
	{ id: "domains", label: "Domains", icon: Globe, component: DomainsPage },
])
