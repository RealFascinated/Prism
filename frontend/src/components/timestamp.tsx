import { Hint } from "@/components/hint"
import { useLocale } from "@/components/locale-provider"
import { formatDateTime, formatRelativeTime } from "@/lib/format"

/**
 * A point in time, relative to now when it is recent, with the full date and time on hover. The
 * server and the browser render it a moment apart, so the text may differ by a unit on hydration.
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
	return (
		<Hint content={formatDateTime(value, locale)}>
			<time
				dateTime={new Date(value).toISOString()}
				className={className}
				suppressHydrationWarning
			>
				{formatRelativeTime(value, Date.now(), locale)}
			</time>
		</Hint>
	)
}
