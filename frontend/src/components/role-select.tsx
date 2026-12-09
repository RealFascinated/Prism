import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"

type RoleSelectProps<T extends string> = {
	id?: string
	value: T
	roles: readonly T[]
	disabled?: boolean
	onChange: (role: T) => void
	"aria-label"?: string
}

const roleLabels: Partial<Record<string, string>> = {
	OWNER: "Owner",
	ADMIN: "Admin",
	MEMBER: "Member",
	VIEWER: "Viewer",
	EDITOR: "Editor",
}

export function roleLabel(role: string | undefined) {
	return roleLabels[role ?? ""] ?? role ?? ""
}

export function RoleSelect<T extends string>({
	id,
	value,
	roles,
	disabled,
	onChange,
	...props
}: RoleSelectProps<T>) {
	const items = roles.map((role) => ({ value: role, label: roleLabel(role) }))
	return (
		<Select
			items={items}
			value={value}
			disabled={disabled}
			onValueChange={(next) => next && onChange(next)}
		>
			<SelectTrigger
				id={id}
				size="sm"
				className="w-28"
				aria-label={props["aria-label"]}
			>
				<SelectValue />
			</SelectTrigger>
			<SelectContent>
				{items.map((item) => (
					<SelectItem key={item.value} value={item.value}>
						{item.label}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	)
}
