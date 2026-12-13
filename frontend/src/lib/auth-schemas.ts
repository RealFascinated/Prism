import { z } from "zod"

/** Mirrors the backend's email format and 254-character limit; keep both in sync. */
export const emailSchema = z
	.string()
	.max(254, "Email is too long.")
	.pipe(z.email("Enter a valid email."))

/** Mirrors the backend password limits in `PasswordRules`; keep both in sync. */
export const passwordSchema = z
	.string()
	.min(10, "Password must be at least 10 characters.")
	.max(128, "Password must be 128 characters or fewer.")

export const resetPasswordSchema = z
	.object({
		newPassword: passwordSchema,
		confirmPassword: z.string(),
	})
	.refine((values) => values.newPassword === values.confirmPassword, {
		path: ["confirmPassword"],
		message: "Passwords do not match.",
	})
