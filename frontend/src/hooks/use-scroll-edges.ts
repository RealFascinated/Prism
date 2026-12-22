import { type CSSProperties, type RefObject, useEffect, useState } from "react"

/** Which horizontal edges of a scroll container still hide content. */
export type ScrollEdges = {
	start: boolean
	end: boolean
}

/** Width of the fade drawn on an edge that hides content. */
const FADE_WIDTH = "24px"

/**
 * Tracks whether a horizontally scrolling element hides content past its start or end edge.
 * It re-checks on scroll, on resize of the container or its children, and when children are
 * added or removed, so the flags stay right as content loads or the window changes width.
 *
 * @param ref the scroll container
 * @returns the edges with content out of view; both false when nothing overflows
 */
export function useScrollEdges(
	ref: RefObject<HTMLElement | null>
): ScrollEdges {
	const [edges, setEdges] = useState<ScrollEdges>({ start: false, end: false })

	useEffect(() => {
		const container = ref.current
		if (!container) {
			return
		}
		const update = () => {
			const start = container.scrollLeft > 1
			const end =
				container.scrollLeft + container.clientWidth < container.scrollWidth - 1
			setEdges((previous) =>
				previous.start === start && previous.end === end
					? previous
					: { start, end }
			)
		}
		const resizeObserver = new ResizeObserver(update)
		const observeContent = () => {
			resizeObserver.observe(container)
			for (const child of container.children) {
				resizeObserver.observe(child)
			}
		}
		const mutationObserver = new MutationObserver(() => {
			observeContent()
			update()
		})
		observeContent()
		mutationObserver.observe(container, { childList: true })
		container.addEventListener("scroll", update, { passive: true })
		update()
		return () => {
			resizeObserver.disconnect()
			mutationObserver.disconnect()
			container.removeEventListener("scroll", update)
		}
	}, [ref])

	return edges
}

/**
 * The inline style that fades the edges with hidden content. It masks the element itself, so the
 * fade shows on any background and never covers content or takes clicks.
 *
 * @param edges the edges that hide content
 * @returns the mask style, empty when neither edge hides content
 */
export function scrollEdgeFadeStyle(edges: ScrollEdges): CSSProperties {
	if (!edges.start && !edges.end) {
		return {}
	}
	const startStop = edges.start ? `transparent 0, #000 ${FADE_WIDTH}` : "#000 0"
	const endStop = edges.end
		? `#000 calc(100% - ${FADE_WIDTH}), transparent 100%`
		: "#000 100%"
	const mask = `linear-gradient(to right, ${startStop}, ${endStop})`
	return { maskImage: mask, WebkitMaskImage: mask }
}
