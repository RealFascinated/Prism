import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import { FormMessage } from "@/components/form-message"
import { CredentialDialog } from "@/components/security/credential-dialog"
import { EnableTwoFactorDialog } from "@/components/security/enable-two-factor-dialog"
import { RecoveryCodesDialog } from "@/components/security/recovery-codes-dialog"
import { SettingsSection } from "@/components/settings-section"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { api } from "@/lib/api"
import { errorMessage } from "@/lib/api-error"
import { requireData, requireOk } from "@/lib/api-request"
import { twoFactorStatusQuery } from "@/lib/queries/auth"
import { queryKeys } from "@/lib/queries/keys"

type Setup = { secret: string; otpauthUri: string }

export function TwoFactorSection() {
	const queryClient = useQueryClient()
	const { data: status } = useQuery(twoFactorStatusQuery)
	const [setup, setSetup] = useState<Setup>()
	const [shownCodes, setShownCodes] = useState<{
		title: string
		codes: string[]
	}>()
	const [regenerateOpen, setRegenerateOpen] = useState(false)
	const [disableOpen, setDisableOpen] = useState(false)

	const refreshStatus = () =>
		queryClient.invalidateQueries({ queryKey: queryKeys.twoFactor() })

	const startSetup = useMutation({
		mutationFn: async () => {
			const response = requireData(await api.POST("/api/v1/auth/2fa/setup"))
			return {
				secret: response.secret ?? "",
				otpauthUri: response.otpauthUri ?? "",
			}
		},
		onSuccess: setSetup,
	})

	if (!status) {
		return null
	}

	return (
		<SettingsSection
			title="Two-factor authentication"
			description="Ask for a code from your authenticator app when you log in."
			action={
				status.enabled ? (
					<Badge>On</Badge>
				) : (
					<Badge variant="secondary">Off</Badge>
				)
			}
		>
			{status.enabled ? (
				<div className="flex flex-col gap-3 rounded-lg border bg-card p-4">
					<p>
						{status.recoveryCodesRemaining} recovery code
						{status.recoveryCodesRemaining === 1 ? "" : "s"} left.
					</p>
					<div className="flex gap-2">
						<Button variant="outline" onClick={() => setRegenerateOpen(true)}>
							Regenerate recovery codes
						</Button>
						<Button variant="destructive" onClick={() => setDisableOpen(true)}>
							Disable
						</Button>
					</div>
				</div>
			) : (
				<div className="flex flex-col items-start gap-3 rounded-lg border bg-card p-4">
					<Button
						disabled={startSetup.isPending}
						onClick={() => startSetup.mutate()}
					>
						{startSetup.isPending ? "Starting…" : "Enable two-factor"}
					</Button>
					{startSetup.error && (
						<FormMessage message={errorMessage(startSetup.error)} />
					)}
				</div>
			)}

			<EnableTwoFactorDialog
				setup={setup}
				onCancel={() => setSetup(undefined)}
				onEnabled={(codes) => {
					setSetup(undefined)
					setShownCodes({ title: "Save your recovery codes", codes })
					void refreshStatus()
				}}
			/>
			<RecoveryCodesDialog
				title={shownCodes?.title ?? ""}
				codes={shownCodes?.codes}
				onDone={() => setShownCodes(undefined)}
			/>
			<CredentialDialog
				open={regenerateOpen}
				onOpenChange={setRegenerateOpen}
				title="Regenerate recovery codes"
				description="Your old codes stop working."
				submitLabel="Regenerate"
				onSubmit={async (password, secondFactor) => {
					if (!("code" in secondFactor)) {
						return
					}
					const response = requireData(
						await api.POST("/api/v1/auth/2fa/recovery-codes/regenerate", {
							body: { password, code: secondFactor.code },
						})
					)
					setShownCodes({
						title: "Save your new recovery codes",
						codes: response.recoveryCodes ?? [],
					})
					await refreshStatus()
				}}
			/>
			<CredentialDialog
				open={disableOpen}
				onOpenChange={setDisableOpen}
				title="Disable two-factor authentication"
				description="Your account will only need a password to log in."
				submitLabel="Disable"
				destructive
				allowRecoveryCode
				onSubmit={async (password, secondFactor) => {
					requireOk(
						await api.POST("/api/v1/auth/2fa/disable", {
							body: { password, ...secondFactor },
						})
					)
					toast.success("Two-factor authentication is off.")
					await refreshStatus()
				}}
			/>
		</SettingsSection>
	)
}
