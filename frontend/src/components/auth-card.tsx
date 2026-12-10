import type { ReactNode } from "react"
import { ThemeSwitcher } from "@/components/theme-switcher"
import {
	Card,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card"

export function AuthCard({
	title,
	description,
	children,
}: {
	title: string
	description: string
	children: ReactNode
}) {
	return (
		<main className="relative flex min-h-svh items-center justify-center px-4 py-16 sm:p-6">
			<div className="absolute top-3 right-3 sm:top-4 sm:right-4">
				<ThemeSwitcher />
			</div>
			<div className="flex w-full max-w-sm flex-col gap-6">
				<div className="flex items-center justify-center gap-2">
					<span className="flex size-7 items-center justify-center rounded-md bg-primary text-[11px] font-semibold text-primary-foreground">
						PR
					</span>
					<span className="text-xl font-semibold tracking-tight">Prism</span>
				</div>
				<Card>
					<CardHeader>
						<CardTitle>{title}</CardTitle>
						<CardDescription>{description}</CardDescription>
					</CardHeader>
					<CardContent>{children}</CardContent>
				</Card>
			</div>
		</main>
	)
}
