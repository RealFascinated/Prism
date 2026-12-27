import { Hint } from "@/components/shared/hint"
import { useLocale } from "@/components/providers/locale-provider"
import { formatDateTime, formatRelativeTime } from "@/lib/format/format"

/**
 * A point in time, relative to now when it is recent, with the full date and time on hover and for
 * screen readers. The server and the browser render it a moment apart, so the text may differ by a
 * unit on hydration.
 *
 * @param props.value the instant, as ISO-8601 or epoch milliseconds
 */
export function Timestamp({ value }: { value: string | number }) {
	const locale = useLocale()
	const exact = formatDateTime(value, locale)
	return (
		<Hint content={exact}>
			<time
				dateTime={new Date(value).toISOString()}
				className="whitespace-nowrap"
				suppressHydrationWarning
			>
				{formatRelativeTime(value, Date.now(), locale)}
				<span className="sr-only">, {exact}</span>
			</time>
		</Hint>
	)
}
