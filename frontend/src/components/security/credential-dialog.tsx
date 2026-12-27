import { useMutation } from "@tanstack/react-query"
import { useState } from "react"
import { FormDialog } from "@/components/shared/form-dialog"
import { Button } from "@/components/ui/button"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { normalizeTwoFactorCode } from "@/lib/account/two-factor"

type SecondFactor = { code: string } | { recoveryCode: string }

type CredentialDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	title: string
	description: string
	submitLabel: string
	destructive?: boolean
	allowRecoveryCode?: boolean
	onSubmit: (password: string, secondFactor: SecondFactor) => Promise<unknown>
}

/** Asks for the password plus an authenticator code (or a recovery code when allowed) before a sensitive change. */
export function CredentialDialog({
	open,
	onOpenChange,
	title,
	description,
	submitLabel,
	destructive,
	allowRecoveryCode,
	onSubmit,
}: CredentialDialogProps) {
	const [password, setPassword] = useState("")
	const [code, setCode] = useState("")
	const [recoveryCode, setRecoveryCode] = useState("")
	const [useRecovery, setUseRecovery] = useState(false)

	function reset() {
		setPassword("")
		setCode("")
		setRecoveryCode("")
		setUseRecovery(false)
	}

	const mutation = useMutation({
		mutationFn: () =>
			onSubmit(
				password,
				useRecovery ? { recoveryCode: recoveryCode.trim() } : { code }
			),
		onSuccess: () => {
			reset()
			onOpenChange(false)
		},
	})

	const ready =
		password.length > 0 &&
		(useRecovery ? !!recoveryCode.trim() : code.length === 6)

	return (
		<FormDialog
			open={open}
			onOpenChange={onOpenChange}
			onClose={() => {
				reset()
				mutation.reset()
			}}
			title={title}
			description={description}
			onSubmit={() => {
				if (ready) {
					mutation.mutate()
				}
			}}
			error={mutation.error}
			pending={mutation.isPending}
			submitLabel={submitLabel}
			pendingLabel="Working…"
			submitDisabled={!ready}
			destructive={destructive}
		>
			<Field>
				<FieldLabel htmlFor="credential-password">Password</FieldLabel>
				<Input
					id="credential-password"
					type="password"
					autoFocus
					autoComplete="current-password"
					value={password}
					onChange={(event) => setPassword(event.target.value)}
				/>
			</Field>
			{useRecovery ? (
				<Field>
					<FieldLabel htmlFor="credential-recovery">Recovery code</FieldLabel>
					<Input
						id="credential-recovery"
						autoComplete="off"
						autoCapitalize="none"
						spellCheck={false}
						value={recoveryCode}
						onChange={(event) => setRecoveryCode(event.target.value)}
					/>
				</Field>
			) : (
				<Field>
					<FieldLabel htmlFor="credential-code">Code</FieldLabel>
					<Input
						id="credential-code"
						inputMode="numeric"
						autoComplete="one-time-code"
						placeholder="123456"
						value={code}
						onChange={(event) =>
							setCode(normalizeTwoFactorCode(event.target.value))
						}
					/>
				</Field>
			)}
			{allowRecoveryCode && (
				<Button
					type="button"
					variant="ghost"
					size="sm"
					className="self-start"
					onClick={() => {
						setUseRecovery(!useRecovery)
						setCode("")
						setRecoveryCode("")
					}}
				>
					{useRecovery ? "Use an authenticator code" : "Use a recovery code"}
				</Button>
			)}
		</FormDialog>
	)
}
