import { PrismLogo } from "@/components/shared/prism-logo"
import {
	Link,
	useRouter,
	type ErrorComponentProps,
} from "@tanstack/react-router"
import { Button } from "@/components/ui/button"
import { ApiError } from "@/lib/http/api-error"

const NETWORK_FAILURE_PATTERN =
	/fetch failed|failed to fetch|networkerror|network request failed|econnrefused|load failed/i

function describeError(error: unknown): { title: string; description: string } {
	if (error instanceof ApiError) {
		return { title: "Something went wrong", description: error.message }
	}
	if (error instanceof Error && NETWORK_FAILURE_PATTERN.test(error.message)) {
		return {
			title: "Can't reach the server",
			description: "Check your connection and try again.",
		}
	}
	return {
		title: "Something went wrong",
		description: "Try again in a moment.",
	}
}

function ErrorLayout(props: {
	title: string
	description: string
	onRetry?: () => void
}) {
	return (
		<div className="flex flex-1 flex-col items-center justify-center gap-6 px-6 py-24 text-center">
			<PrismLogo />
			<div className="flex flex-col gap-2">
				<h1 className="text-xl font-semibold">{props.title}</h1>
				<p className="max-w-sm text-sm text-muted-foreground">
					{props.description}
				</p>
			</div>
			<div className="flex items-center gap-2">
				{props.onRetry && <Button onClick={props.onRetry}>Try again</Button>}
				<Button variant="outline" render={<Link to="/" />} nativeButton={false}>
					Go to home
				</Button>
			</div>
		</div>
	)
}

export function ErrorPage({ error, reset }: ErrorComponentProps) {
	const router = useRouter()
	const { title, description } = describeError(error)

	return (
		<ErrorLayout
			title={title}
			description={description}
			onRetry={() => {
				reset()
				void router.invalidate()
			}}
		/>
	)
}

export function NotFoundPage() {
	return (
		<ErrorLayout
			title="Page not found"
			description="This page doesn't exist or was moved."
		/>
	)
}
