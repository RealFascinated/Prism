import { useMutation } from "@tanstack/react-query"
import { useState } from "react"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import { Field, FieldGroup, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/api"
import { ApiError, errorMessage, toApiError } from "@/lib/api-error"
import {
	isCompleteTwoFactorCode,
	normalizeTwoFactorCode,
} from "@/lib/two-factor"

type TwoFactorStepProps = {
	challengeToken: string
	onSuccess: () => Promise<void>
	onRestart: (message?: string) => void
}

export function TwoFactorStep({
	challengeToken,
	onSuccess,
	onRestart,
}: TwoFactorStepProps) {
	const [useRecovery, setUseRecovery] = useState(false)
	const [code, setCode] = useState("")
	const [recoveryCode, setRecoveryCode] = useState("")

	const verify = useMutation({
		mutationFn: async (
			credential: { code: string } | { recoveryCode: string }
		) => {
			const { error, response } = await api.POST("/api/v1/auth/login/2fa", {
				body: { challengeToken, ...credential },
			})
			if (!response.ok) {
				throw toApiError(error, response)
			}
		},
		onSuccess,
		onError: (error) => {
			if (error instanceof ApiError && error.code === "invalid_challenge") {
				onRestart(errorMessage(error))
			}
			setCode("")
		},
	})

	function submitRecoveryCode() {
		const trimmed = recoveryCode.trim()
		if (trimmed) {
			verify.mutate({ recoveryCode: trimmed })
		}
	}

	return (
		<form
			method="post"
			noValidate
			onSubmit={(event) => {
				event.preventDefault()
				if (useRecovery) {
					submitRecoveryCode()
				} else if (isCompleteTwoFactorCode(code)) {
					verify.mutate({ code })
				}
			}}
		>
			<FieldGroup>
				{useRecovery ? (
					<Field>
						<FieldLabel htmlFor="recovery-code">Recovery code</FieldLabel>
						<Input
							id="recovery-code"
							autoFocus
							autoComplete="off"
							autoCapitalize="none"
							spellCheck={false}
							value={recoveryCode}
							onChange={(event) => setRecoveryCode(event.target.value)}
						/>
					</Field>
				) : (
					<Field>
						<FieldLabel htmlFor="two-factor-code">Code</FieldLabel>
						<Input
							id="two-factor-code"
							autoFocus
							inputMode="numeric"
							autoComplete="one-time-code"
							placeholder="123456"
							maxLength={7}
							className="text-center font-mono text-lg tracking-[0.3em]"
							value={code}
							onChange={(event) => {
								const next = normalizeTwoFactorCode(event.target.value)
								setCode(next)
								if (isCompleteTwoFactorCode(next) && !verify.isPending) {
									verify.mutate({ code: next })
								}
							}}
						/>
					</Field>
				)}
				{verify.error && <FormMessage message={errorMessage(verify.error)} />}
				<Button
					type="submit"
					disabled={
						verify.isPending ||
						(useRecovery
							? !recoveryCode.trim()
							: !isCompleteTwoFactorCode(code))
					}
				>
					{verify.isPending ? "Verifying…" : "Verify"}
				</Button>
				<Button
					type="button"
					variant="ghost"
					onClick={() => {
						setUseRecovery(!useRecovery)
						setCode("")
						setRecoveryCode("")
						verify.reset()
					}}
				>
					{useRecovery ? "Use an authenticator code" : "Use a recovery code"}
				</Button>
				<Button type="button" variant="ghost" onClick={() => onRestart()}>
					Back
				</Button>
			</FieldGroup>
		</form>
	)
}
