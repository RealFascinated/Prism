import type { components } from "@/api/schema"
import { useMutation } from "@tanstack/react-query"
import { QRCodeSVG } from "qrcode.react"
import { useState } from "react"
import { FormDialog } from "@/components/shared/form-dialog"
import { CopyButton } from "@/components/shared/copy-button"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import {
	isCompleteTwoFactorCode,
	normalizeTwoFactorCode,
} from "@/lib/account/two-factor"

type EnableTwoFactorDialogProps = {
	setup: components["schemas"]["TwoFactorSetupResponse"] | undefined
	onCancel: () => void
	onEnabled: (recoveryCodes: string[]) => void
}

export function EnableTwoFactorDialog({
	setup,
	onCancel,
	onEnabled,
}: EnableTwoFactorDialogProps) {
	const [code, setCode] = useState("")
	const enable = useMutation({
		mutationFn: async (value: string) =>
			requireData(
				await api.POST("/api/v1/auth/2fa/enable", { body: { code: value } })
			).recoveryCodes,
		onSuccess: (recoveryCodes) => {
			setCode("")
			onEnabled(recoveryCodes)
		},
	})

	return (
		<FormDialog
			open={!!setup}
			onOpenChange={(next) => {
				if (!next) {
					onCancel()
				}
			}}
			onClose={() => {
				setCode("")
				enable.reset()
			}}
			title="Enable two-factor authentication"
			description="Scan the QR code with your authenticator app, then enter the code it shows."
			onSubmit={() => {
				if (isCompleteTwoFactorCode(code)) {
					enable.mutate(code)
				}
			}}
			error={enable.error}
			pending={enable.isPending}
			submitLabel="Enable"
			pendingLabel="Enabling…"
			submitDisabled={!isCompleteTwoFactorCode(code)}
		>
			{setup && (
				<>
					<div className="flex justify-center">
						<div className="rounded-md bg-white p-3">
							<QRCodeSVG value={setup.otpauthUri} size={160} />
						</div>
					</div>
					<div className="flex flex-col gap-1.5">
						<span className="text-muted-foreground">
							Can't scan? Enter this key instead.
						</span>
						<div className="flex items-center gap-2">
							<code className="min-w-0 flex-1 rounded-md border bg-muted/40 px-2 py-1 font-mono text-[13px] break-all">
								{setup.secret}
							</code>
							<CopyButton text={setup.secret} />
						</div>
					</div>
					<Field>
						<FieldLabel htmlFor="enable-code">Code</FieldLabel>
						<Input
							id="enable-code"
							autoFocus
							inputMode="numeric"
							autoComplete="one-time-code"
							placeholder="123456"
							value={code}
							onChange={(event) =>
								setCode(normalizeTwoFactorCode(event.target.value))
							}
						/>
					</Field>
				</>
			)}
		</FormDialog>
	)
}
