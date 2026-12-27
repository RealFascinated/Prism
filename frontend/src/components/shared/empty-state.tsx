import { Button } from "@/components/ui/button"
import type { ReactElement, ReactNode } from "react"
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyTitle,
} from "@/components/ui/empty"

type EmptyStateProps = {
	title: string
	description?: string
	children?: ReactNode
}

export function EmptyState({ title, description, children }: EmptyStateProps) {
	return (
		<Empty className="border">
			<EmptyHeader>
				<EmptyTitle>{title}</EmptyTitle>
				{description && <EmptyDescription>{description}</EmptyDescription>}
			</EmptyHeader>
			{children && <EmptyContent>{children}</EmptyContent>}
		</Empty>
	)
}

export function EntityNotFound({
	title,
	description,
	back,
	label,
}: {
	title: string
	description?: string
	back: ReactElement
	label: string
}) {
	return (
		<EmptyState title={title} description={description}>
			<Button variant="outline" nativeButton={false} render={back}>
				{label}
			</Button>
		</EmptyState>
	)
}
