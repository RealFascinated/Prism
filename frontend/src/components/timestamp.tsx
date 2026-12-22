import { Hint } from "@/components/hint"
import { useLocale } from "@/components/locale-provider"
import { formatDateTime, formatRelativeTime } from "@/lib/format"
import { cn } from "cn"

/**
 * A point in time, relative to now when it is recent, with the full date and time on hover and for
 * screen readers. The server and the browser render it a moment apart, so the text may differ by a
 * unit on hydration.
 *
 * @param props.value the instant, as ISO-8601 or epoch milliseconds
 */
export function Timestamp({
	value,
	className,
}: {
	value: string | number
	className?: string
}) {
	const locale = useLocale()
	const exact = formatDateTime(value, locale)
	return (
		<Hint content={exact}>
			<time
				dateTime={new Date(value).toISOString()}
				className={cn("whitespace-nowrap", className)}
				suppressHydrationWarning
			>
				{formatRelativeTime(value, Date.now(), locale)}
				<span className="sr-only">, {exact}</span>
			</time>
		</Hint>
	)
}
