import { ServerIcon } from "lucide-react"
import { softwareLabel } from "@/lib/queries/servers/server-analytics"

const softwareLogoPaths: Record<string, string> = {
	paper: "/software/paper.png",
	folia: "/software/folia.png",
	velocity: "/software/velocity.svg",
}

type ServerSoftwareIconProps = {
	software: string
}

/**
 * The software logo of a server, sized for a sidebar row. Software without an official
 * logo (BungeeCord, anything registered later) shows a generic server icon.
 *
 * @param software the software the server registered with
 */
export function ServerSoftwareIcon({ software }: ServerSoftwareIconProps) {
	const label = softwareLabel(software)
	const logoPath = softwareLogoPaths[software]
	if (logoPath) {
		return (
			<img
				src={logoPath}
				alt={label}
				title={label}
				className="size-4 shrink-0"
			/>
		)
	}
	return (
		<ServerIcon role="img" aria-label={label} className="size-4 shrink-0" />
	)
}
