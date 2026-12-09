import { cn } from "cn"

const sizeClasses = {
	sm: "size-5 rounded-md text-[9px]",
	md: "size-7 rounded-md text-[11px]",
	lg: "size-16 rounded-lg text-xl",
} as const

const tileColors = [
	"bg-chart-1",
	"bg-chart-2",
	"bg-chart-3",
	"bg-chart-4",
	"bg-chart-5",
] as const

type ProjectIconProps = {
	project: { id?: string; name?: string; iconUpdatedAt?: string }
	size?: keyof typeof sizeClasses
	className?: string
}

function initialsOf(name: string | undefined) {
	const words = (name ?? "").trim().split(/\s+/).filter(Boolean)
	if (words.length === 0) {
		return "?"
	}
	const letters =
		words.length > 1 ? words[0][0] + words[1][0] : words[0].slice(0, 2)
	return letters.toUpperCase()
}

/** Picks the same tile colour for a project on every render by hashing its id. */
function tileColorOf(id: string | undefined) {
	let hash = 0
	for (const character of id ?? "") {
		hash = (hash * 31 + character.charCodeAt(0)) >>> 0
	}
	return tileColors[hash % tileColors.length]
}

export function ProjectIcon({
	project,
	size = "md",
	className,
}: ProjectIconProps) {
	if (project.iconUpdatedAt) {
		return (
			<img
				src={`/api/v1/projects/${project.id}/icon?v=${encodeURIComponent(project.iconUpdatedAt)}`}
				alt=""
				className={cn(
					"shrink-0 bg-muted object-cover",
					sizeClasses[size],
					className
				)}
			/>
		)
	}
	return (
		<span
			aria-hidden
			className={cn(
				"flex shrink-0 items-center justify-center font-semibold text-white",
				tileColorOf(project.id),
				sizeClasses[size],
				className
			)}
		>
			{initialsOf(project.name)}
		</span>
	)
}
