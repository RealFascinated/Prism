import type { components } from "@/api/schema"
import { zodResolver } from "@hookform/resolvers/zod"
import { CopyIcon, PencilIcon, PlusIcon, Trash2Icon } from "lucide-react"
import { useMemo, useState } from "react"
import { Controller, useForm } from "react-hook-form"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { DashboardRevisions } from "@/components/dashboard/dashboard-revisions"
import { OptionSelect } from "@/components/shared/option-select"
import {
	ActorKindSelect,
	EventNameInput,
	PropertyInput,
	ValueInput,
} from "@/components/panel-editor/registry-inputs"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import {
	Sheet,
	SheetContent,
	SheetDescription,
	SheetHeader,
	SheetTitle,
} from "@/components/ui/sheet"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import type { DraftContent } from "@/lib/dashboard/dashboard-draft"
import {
	formToVariable,
	maxVariables,
	settingsErrors,
	type VariableFormValues,
	variableFormSchema,
	variableToForm,
} from "@/lib/dashboard/dashboard-settings"
import {
	type DashboardVariable,
	isRow,
	panelTypeLabels,
	refreshOptionLabels,
} from "@/lib/dashboard/dashboards"
import {
	countVariableUses,
	variableToken,
} from "@/lib/dashboard/dashboard-variables"
import { actorIdField } from "@/lib/panels/property-keys"
import { useDefaultActorKind } from "@/lib/panels/registry"

type DashboardSettingsSheetProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	projectId: string
	dashboardId: string
	canRestore: boolean
	content: DraftContent
	onRestored: (dashboard: components["schemas"]["DashboardResponse"]) => void
	onSetName: (name: string) => void
	onSetTime: (time: { from: string; to: string }) => void
	onSetRefresh: (refresh: string) => void
	onAddVariable: (variable: DashboardVariable) => void
	onUpdateVariable: (name: string, variable: DashboardVariable) => void
	onDeleteVariable: (name: string) => void
	onUpdatePanel: (
		id: string,
		changes: { title?: string; description?: string }
	) => void
	onEditPanel: (id: string) => void
	onDuplicatePanel: (id: string) => void
	onDeletePanel: (id: string) => void
	onDeleteRow: (id: string) => void
	onRenameRow: (id: string, title: string) => void
}

/** Dashboard-wide settings; every change goes into the draft and is saved with the dashboard. */
export function DashboardSettingsSheet({
	open,
	onOpenChange,
	projectId,
	dashboardId,
	canRestore,
	content,
	onRestored,
	onSetName,
	onSetTime,
	onSetRefresh,
	onAddVariable,
	onUpdateVariable,
	onDeleteVariable,
	onUpdatePanel,
	onEditPanel,
	onDuplicatePanel,
	onDeletePanel,
	onDeleteRow,
	onRenameRow,
}: DashboardSettingsSheetProps) {
	const errors = settingsErrors(content)
	return (
		<Sheet open={open} onOpenChange={onOpenChange}>
			<SheetContent className="data-[side=right]:sm:max-w-xl">
				<SheetHeader>
					<SheetTitle>Dashboard settings</SheetTitle>
					<SheetDescription>
						Changes are saved with the dashboard when you press Save.
					</SheetDescription>
				</SheetHeader>
				<Tabs defaultValue="general" className="min-h-0 flex-1 px-6 pb-6">
					<TabsList variant="line" className="p-0">
						<TabsTrigger value="general" className="first:pl-0">
							General
						</TabsTrigger>
						<TabsTrigger value="variables">Variables</TabsTrigger>
						<TabsTrigger value="panels">Panels</TabsTrigger>
						<TabsTrigger value="revisions">Revisions</TabsTrigger>
					</TabsList>
					<TabsContent value="general" className="overflow-y-auto">
						<FieldGroup>
							<Field data-invalid={!!errors.name}>
								<FieldLabel htmlFor="dashboard-settings-name">Name</FieldLabel>
								<Input
									id="dashboard-settings-name"
									autoComplete="off"
									aria-invalid={!!errors.name}
									value={content.name}
									onChange={(event) => onSetName(event.target.value)}
								/>
								<FieldError>{errors.name}</FieldError>
							</Field>
							<div className="grid grid-cols-2 gap-4">
								<Field data-invalid={!!errors.from}>
									<FieldLabel htmlFor="dashboard-settings-from">
										Default range from
									</FieldLabel>
									<Input
										id="dashboard-settings-from"
										aria-describedby="dashboard-settings-range-help"
										autoComplete="off"
										aria-invalid={!!errors.from}
										value={content.time.from}
										onChange={(event) =>
											onSetTime({ ...content.time, from: event.target.value })
										}
									/>
									<FieldError>{errors.from}</FieldError>
								</Field>
								<Field data-invalid={!!errors.to}>
									<FieldLabel htmlFor="dashboard-settings-to">
										Default range to
									</FieldLabel>
									<Input
										id="dashboard-settings-to"
										aria-describedby="dashboard-settings-range-help"
										autoComplete="off"
										aria-invalid={!!errors.to}
										value={content.time.to}
										onChange={(event) =>
											onSetTime({ ...content.time, to: event.target.value })
										}
									/>
									<FieldError>{errors.to}</FieldError>
								</Field>
							</div>
							<p
								id="dashboard-settings-range-help"
								className="text-sm text-muted-foreground"
							>
								Use times like now-24h or now-7d. Viewers can still pick another
								range.
							</p>
							<Field>
								<FieldLabel htmlFor="dashboard-settings-refresh">
									Default refresh
								</FieldLabel>
								<OptionSelect
									id="dashboard-settings-refresh"
									value={content.refresh}
									onValueChange={onSetRefresh}
									options={refreshOptionLabels}
									className="w-full"
								/>
							</Field>
						</FieldGroup>
					</TabsContent>
					<TabsContent value="variables" className="overflow-y-auto">
						<VariablesSection
							projectId={projectId}
							content={content}
							onAdd={onAddVariable}
							onUpdate={onUpdateVariable}
							onDelete={onDeleteVariable}
						/>
					</TabsContent>
					<TabsContent value="panels" className="overflow-y-auto">
						<ul className="flex flex-col gap-2">
							{content.panels.map((panel) =>
								isRow(panel) ? (
									<li
										key={panel.id}
										className="flex items-center gap-2 rounded-md border bg-muted/40 p-2"
									>
										<PanelTitleInput
											title={panel.title}
											onCommit={(title) => onRenameRow(panel.id, title)}
										/>
										<Badge variant="secondary">Row</Badge>
										<Button
											variant="ghost"
											size="icon-sm"
											aria-label={`Delete row ${panel.title}`}
											onClick={() => onDeleteRow(panel.id)}
										>
											<Trash2Icon />
										</Button>
									</li>
								) : (
									<li
										key={panel.id}
										className="flex flex-col gap-2 rounded-md border p-2"
									>
										<div className="flex items-center gap-2 max-md:flex-wrap">
											<PanelTitleInput
												title={panel.title}
												onCommit={(title) => onUpdatePanel(panel.id, { title })}
											/>
											<Badge variant="secondary" className="max-md:mr-auto">
												{panelTypeLabels[panel.type]}
											</Badge>
											<Button
												variant="ghost"
												size="icon-sm"
												aria-label={`Edit ${panel.title}`}
												onClick={() => onEditPanel(panel.id)}
											>
												<PencilIcon />
											</Button>
											<Button
												variant="ghost"
												size="icon-sm"
												aria-label={`Duplicate ${panel.title}`}
												onClick={() => onDuplicatePanel(panel.id)}
											>
												<CopyIcon />
											</Button>
											<Button
												variant="ghost"
												size="icon-sm"
												aria-label={`Delete ${panel.title}`}
												onClick={() => onDeletePanel(panel.id)}
											>
												<Trash2Icon />
											</Button>
										</div>
										<PanelDescriptionInput
											title={panel.title}
											description={panel.description ?? ""}
											onCommit={(description) =>
												onUpdatePanel(panel.id, {
													description: description || undefined,
												})
											}
										/>
									</li>
								)
							)}
							{content.panels.length === 0 && (
								<li className="text-sm text-muted-foreground">
									This dashboard has no panels.
								</li>
							)}
						</ul>
					</TabsContent>
					<TabsContent value="revisions" className="overflow-y-auto">
						<DashboardRevisions
							projectId={projectId}
							dashboardId={dashboardId}
							canRestore={canRestore}
							onRestored={onRestored}
						/>
					</TabsContent>
				</Tabs>
			</SheetContent>
		</Sheet>
	)
}

type CommitInputProps = {
	ariaLabel: string
	placeholder?: string
	maxLength: number
	/** The saved value, shown until the user starts typing. */
	current: string
	/** When false, an empty result is dropped and the saved value stays. */
	allowEmpty: boolean
	onCommit: (value: string) => void
}

/** Saves on Enter or when focus leaves, so each edit is one save; the text is trimmed and cut to maxLength. */
function CommitInput({
	ariaLabel,
	placeholder,
	maxLength,
	current,
	allowEmpty,
	onCommit,
}: CommitInputProps) {
	const [text, setText] = useState(current)
	const [editing, setEditing] = useState(false)
	const shown = editing ? text : current
	const commit = () => {
		setEditing(false)
		const next = text.trim().slice(0, maxLength)
		if ((allowEmpty || next !== "") && next !== current) {
			onCommit(next)
		}
	}
	return (
		<Input
			aria-label={ariaLabel}
			placeholder={placeholder}
			autoComplete="off"
			maxLength={maxLength}
			value={shown}
			onFocus={() => {
				setText(current)
				setEditing(true)
			}}
			onChange={(event) => setText(event.target.value)}
			onBlur={commit}
			onKeyDown={(event) => {
				if (event.key === "Enter") {
					event.currentTarget.blur()
				}
			}}
		/>
	)
}

type PanelTitleInputProps = { title: string; onCommit: (title: string) => void }

/** Renames on Enter or when focus leaves; an empty title goes back to the old one. */
function PanelTitleInput({ title, onCommit }: PanelTitleInputProps) {
	return (
		<CommitInput
			ariaLabel={`Title of ${title}`}
			maxLength={100}
			current={title}
			allowEmpty={false}
			onCommit={onCommit}
		/>
	)
}

type PanelDescriptionInputProps = {
	title: string
	description: string
	onCommit: (description: string) => void
}

/** Saves on Enter or when focus leaves; an empty description removes it. */
function PanelDescriptionInput({
	title,
	description,
	onCommit,
}: PanelDescriptionInputProps) {
	return (
		<CommitInput
			ariaLabel={`Description of ${title}`}
			placeholder="Description"
			maxLength={300}
			current={description}
			allowEmpty={true}
			onCommit={onCommit}
		/>
	)
}

type VariablesSectionProps = {
	projectId: string
	content: DraftContent
	onAdd: (variable: DashboardVariable) => void
	onUpdate: (name: string, variable: DashboardVariable) => void
	onDelete: (name: string) => void
}

function VariablesSection({
	projectId,
	content,
	onAdd,
	onUpdate,
	onDelete,
}: VariablesSectionProps) {
	const [editing, setEditing] = useState<{ original?: string } | null>(null)
	const [deleting, setDeleting] = useState<string | null>(null)
	const deletingUses = deleting
		? countVariableUses(content.panels, deleting)
		: 0

	if (editing) {
		const original = content.variables.find(
			(variable) => variable.name === editing.original
		)
		return (
			<VariableForm
				key={editing.original ?? "new"}
				projectId={projectId}
				original={original}
				takenNames={content.variables
					.map((variable) => variable.name)
					.filter((name) => name !== editing.original)}
				onCancel={() => setEditing(null)}
				onSubmit={(variable) => {
					if (editing.original) {
						onUpdate(editing.original, variable)
					} else {
						onAdd(variable)
					}
					setEditing(null)
				}}
			/>
		)
	}

	return (
		<div className="flex flex-col gap-3">
			<p className="text-sm text-muted-foreground">
				Variables add a dropdown above the panels. Use one as a filter value,
				like {variableToken("name")}.
			</p>
			<ul className="flex flex-col gap-2">
				{content.variables.map((variable) => (
					<li
						key={variable.name}
						className="flex items-center gap-2 rounded-md border p-2"
					>
						<div className="flex min-w-0 flex-1 flex-col">
							<span className="truncate text-[13px] font-medium">
								{variable.label ?? variable.name}
							</span>
							<span className="truncate text-xs text-muted-foreground">
								{variableToken(variable.name)} · {variable.property}
							</span>
						</div>
						<Button
							variant="ghost"
							size="icon-sm"
							aria-label={`Edit ${variable.name}`}
							onClick={() => setEditing({ original: variable.name })}
						>
							<PencilIcon />
						</Button>
						<Button
							variant="ghost"
							size="icon-sm"
							aria-label={`Delete ${variable.name}`}
							onClick={() => setDeleting(variable.name)}
						>
							<Trash2Icon />
						</Button>
					</li>
				))}
				{content.variables.length === 0 && (
					<li className="text-sm text-muted-foreground">No variables yet.</li>
				)}
			</ul>
			<Button
				variant="outline"
				size="sm"
				className="self-start"
				disabled={content.variables.length >= maxVariables}
				onClick={() => setEditing({})}
			>
				<PlusIcon />
				Add variable
			</Button>
			<ConfirmDialog
				open={deleting !== null}
				onOpenChange={(open) => !open && setDeleting(null)}
				title="Delete this variable?"
				description={
					deletingUses > 0
						? `${deletingUses} ${deletingUses === 1 ? "panel uses" : "panels use"} ${variableToken(deleting ?? "")} in a filter. Those filters will stop working until you change them.`
						: `"${deleting ?? ""}" is removed when you save the dashboard.`
				}
				confirmLabel="Delete variable"
				destructive
				onConfirm={async () => {
					if (deleting) {
						onDelete(deleting)
					}
				}}
			/>
		</div>
	)
}

type VariableFormProps = {
	projectId: string
	original: DashboardVariable | undefined
	takenNames: string[]
	onCancel: () => void
	onSubmit: (variable: DashboardVariable) => void
}

function VariableForm({
	projectId,
	original,
	takenNames,
	onCancel,
	onSubmit,
}: VariableFormProps) {
	const schema = useMemo(() => variableFormSchema(takenNames), [takenNames])
	const form = useForm<VariableFormValues>({
		resolver: zodResolver(schema),
		defaultValues: variableToForm(original),
	})
	const { errors } = form.formState
	const property = form.watch("property")
	const actorKind = form.watch("actorKind")
	const setActorKind = form.setValue
	useDefaultActorKind(projectId, actorKind, (kind) =>
		setActorKind("actorKind", kind)
	)
	const eventName = form.watch("eventName").trim() || undefined

	return (
		<form
			noValidate
			onSubmit={form.handleSubmit((values) => onSubmit(formToVariable(values)))}
		>
			<FieldGroup>
				<Field data-invalid={!!errors.name}>
					<FieldLabel htmlFor="variable-name">Name</FieldLabel>
					<Input
						id="variable-name"
						autoComplete="off"
						aria-invalid={!!errors.name}
						{...form.register("name")}
					/>
					<FieldDescription>
						Filters use it as {variableToken("name")}. Letters, digits and
						underscores only.
					</FieldDescription>
					<FieldError errors={[errors.name]} />
				</Field>
				<Field data-invalid={!!errors.label}>
					<FieldLabel htmlFor="variable-label">Label (optional)</FieldLabel>
					<Input
						id="variable-label"
						autoComplete="off"
						placeholder="Shown above the dropdown"
						aria-invalid={!!errors.label}
						{...form.register("label")}
					/>
					<FieldError errors={[errors.label]} />
				</Field>
				<Field>
					<FieldLabel htmlFor="variable-event">Event (optional)</FieldLabel>
					<Controller
						control={form.control}
						name="eventName"
						render={({ field }) => (
							<EventNameInput
								id="variable-event"
								projectId={projectId}
								value={field.value}
								onValueChange={field.onChange}
							/>
						)}
					/>
					<FieldDescription>
						Only narrows the property suggestions below.
					</FieldDescription>
				</Field>
				<Field data-invalid={!!errors.property}>
					<FieldLabel htmlFor="variable-property">Property</FieldLabel>
					<Controller
						control={form.control}
						name="property"
						render={({ field }) => (
							<PropertyInput
								id="variable-property"
								projectId={projectId}
								eventName={eventName}
								withBuiltIns
								value={field.value}
								onValueChange={field.onChange}
								invalid={!!errors.property}
								placeholder="Choose a property"
							/>
						)}
					/>
					<FieldDescription>Its values fill the dropdown.</FieldDescription>
					<FieldError errors={[errors.property]} />
				</Field>
				{property === actorIdField && (
					<Field data-invalid={!!errors.actorKind}>
						<FieldLabel htmlFor="variable-actor-kind">Actor kind</FieldLabel>
						<Controller
							control={form.control}
							name="actorKind"
							render={({ field }) => (
								<ActorKindSelect
									id="variable-actor-kind"
									projectId={projectId}
									value={field.value}
									onValueChange={field.onChange}
									aria-label="Actor kind"
								/>
							)}
						/>
						<FieldError errors={[errors.actorKind]} />
					</Field>
				)}
				<Field>
					<FieldLabel htmlFor="variable-default">
						Default value (optional)
					</FieldLabel>
					<Controller
						control={form.control}
						name="defaultValue"
						render={({ field }) => (
							<ValueInput
								id="variable-default"
								projectId={projectId}
								eventName={eventName}
								property={property}
								actorKind={actorKind}
								variableNames={[]}
								value={field.value}
								onValueChange={field.onChange}
								placeholder="All"
							/>
						)}
					/>
					<FieldDescription>
						Leave empty to start with every value.
					</FieldDescription>
				</Field>
				<div className="flex justify-end gap-2">
					<Button type="button" variant="outline" onClick={onCancel}>
						Cancel
					</Button>
					<Button type="submit">
						{original ? "Update variable" : "Add variable"}
					</Button>
				</div>
			</FieldGroup>
		</form>
	)
}
