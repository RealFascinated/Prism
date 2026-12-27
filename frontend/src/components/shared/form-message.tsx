/**
 * Inline error text for a form or list. `role="alert"` makes assistive tech announce it when it appears.
 */
export function FormMessage({ message }: { message: string }) {
	return (
		<p role="alert" className="text-sm text-destructive">
			{message}
		</p>
	)
}
