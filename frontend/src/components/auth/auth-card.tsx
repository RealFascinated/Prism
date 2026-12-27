import { PrismLogo } from "@/components/shared/prism-logo"
import type { ReactNode } from "react"
import { ThemeSwitcher } from "@/components/providers/theme-switcher"
import {
	Card,
	CardContent,
	CardDescription,
	CardHeader,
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
					<PrismLogo />
				</div>
				<Card>
					<CardHeader>
						<h1
							data-slot="card-title"
							className="font-heading text-[15px] font-semibold"
						>
							{title}
						</h1>
						<CardDescription>{description}</CardDescription>
					</CardHeader>
					<CardContent>{children}</CardContent>
				</Card>
			</div>
		</main>
	)
}
