import McUtils from "mcutils-js-api"
import { cn } from "cn"

const players = new McUtils().player()

export function PlayerHead({
	actorId,
	className,
}: {
	actorId: string
	className?: string
}) {
	return (
		<img
			key={actorId}
			src={players.skinUrl(actorId, "FACE", { size: 64, overlays: true })}
			alt=""
			width={32}
			height={32}
			loading="lazy"
			referrerPolicy="no-referrer"
			className={cn(
				"size-8 shrink-0 rounded-sm [image-rendering:pixelated]",
				className
			)}
			onError={(event) => {
				event.currentTarget.hidden = true
			}}
		/>
	)
}
