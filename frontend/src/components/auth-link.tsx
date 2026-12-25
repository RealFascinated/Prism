import { Link } from "@tanstack/react-router"
import type { ComponentProps } from "react"

/** Underlined link between auth pages, such as log in and forgot password. */
export function AuthLink({
	className,
	...linkProps
}: ComponentProps<typeof Link> & { className?: string }) {
	const baseClassName =
		"text-primary underline underline-offset-4 max-md:-my-2.5 max-md:inline-block max-md:py-2.5"
	return (
		<Link
			{...linkProps}
			className={className ? `${baseClassName} ${className}` : baseClassName}
		/>
	)
}
