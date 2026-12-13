import { useMutation } from "@tanstack/react-query"
import { QRCodeSVG } from "qrcode.react"
import { useState } from "react"
import { CopyButton } from "@/components/copy-button"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/api"
import { errorMessage } from "@/lib/api-error"
import { requireData } from "@/lib/api-request"
import {
	isCompleteTwoFactorCode,
	normalizeTwoFactorCode,
} from "@/lib/two-factor"

type EnableTwoFactorDialogProps = {
	setup: { secret: string; otpauthUri: string } | undefined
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
			).recoveryCodes ?? [],
		onSuccess: (recoveryCodes) => {
			setCode("")
			onEnabled(recoveryCodes)
		},
	})

	return (
		<Dialog
			open={!!setup}
			onOpenChange={(next) => {
				if (!next) {
					setCode("")
					enable.reset()
					onCancel()
				}
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Enable two-factor authentication</DialogTitle>
					<DialogDescription>
						Scan the QR code with your authenticator app, then enter the code it
						shows.
					</DialogDescription>
				</DialogHeader>
				{setup && (
					<form
						noValidate
						className="flex flex-col gap-4"
						onSubmit={(event) => {
							event.preventDefault()
							if (isCompleteTwoFactorCode(code)) {
								enable.mutate(code)
							}
						}}
					>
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
						{enable.error && (
							<FormMessage message={errorMessage(enable.error)} />
						)}
						<DialogFooter>
							<Button type="button" variant="outline" onClick={onCancel}>
								Cancel
							</Button>
							<Button
								type="submit"
								disabled={enable.isPending || !isCompleteTwoFactorCode(code)}
							>
								{enable.isPending ? "Enabling…" : "Enable"}
							</Button>
						</DialogFooter>
					</form>
				)}
			</DialogContent>
		</Dialog>
	)
}
