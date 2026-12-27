import * as React from "react"
import { fitScale } from "@/lib/fit-text"
import { cn } from "cn"

type FitTextProps = {
	children: string
	className?: string
}

/**
 * One-line text that shrinks with `--fit` below the font size set by `className`
 * until it fits its container. Below the 0.75rem floor it is cut with an
 * ellipsis at the end, and the full text stays in the title.
 */
export function FitText({ children, className }: FitTextProps) {
	const containerRef = React.useRef<HTMLDivElement>(null)
	const textRef = React.useRef<HTMLSpanElement>(null)

	React.useLayoutEffect(() => {
		const container = containerRef.current
		const text = textRef.current
		if (!container || !text) {
			return
		}
		const update = () => {
			text.style.setProperty("--fit", "1")
			text.style.setProperty(
				"--fit",
				String(fitScale(text.scrollWidth, container.clientWidth))
			)
		}
		update()
		const observer = new ResizeObserver(update)
		observer.observe(container)
		return () => observer.disconnect()
	}, [children])

	return (
		<div
			ref={containerRef}
			className="w-full min-w-0 overflow-hidden text-center"
		>
			<span
				ref={textRef}
				title={children}
				className={cn(
					"inline-block max-w-full overflow-hidden align-top [font-size:max(0.75rem,calc(var(--fit,1)*var(--fit-size)))] text-ellipsis whitespace-nowrap",
					className
				)}
			>
				{children}
			</span>
		</div>
	)
}
