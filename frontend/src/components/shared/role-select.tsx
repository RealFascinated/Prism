import { OptionSelect } from "@/components/shared/option-select"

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
	return (
		<OptionSelect
			id={id}
			size="sm"
			className="w-28"
			aria-label={props["aria-label"]}
			value={value}
			disabled={disabled}
			options={
				Object.fromEntries(
					roles.map((role) => [role, roleLabel(role)])
				) as Record<T, string>
			}
			onValueChange={onChange}
		/>
	)
}
