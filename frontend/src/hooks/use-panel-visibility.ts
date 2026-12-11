import { useEffect, useRef, useState } from "react"

const listeners = new WeakMap<Element, (visible: boolean) => void>()
let observer: IntersectionObserver | undefined

function sharedObserver(): IntersectionObserver {
	observer ??= new IntersectionObserver(
		(entries) => {
			for (const entry of entries) {
				listeners.get(entry.target)?.(entry.isIntersecting)
			}
		},
		{ rootMargin: "100px" }
	)
	return observer
}

/**
 * Tells a panel whether it is on screen. Every panel shares one observer, and the answer is kept in a ref so
 * reading it from a query never re-renders the panel; pass `trackState` to also get it as state.
 *
 * @returns `elementRef` for the panel's root element, `visibleRef` (undefined until the first report), and
 * `visible`, which only changes when `trackState` is set
 */
export function usePanelVisibility(trackState: boolean) {
	const elementRef = useRef<HTMLElement>(null)
	const visibleRef = useRef<boolean | undefined>(undefined)
	const [visible, setVisible] = useState<boolean | undefined>(undefined)

	useEffect(() => {
		const element = elementRef.current
		if (!element || typeof IntersectionObserver === "undefined") {
			return
		}
		listeners.set(element, (next) => {
			visibleRef.current = next
			if (trackState) {
				setVisible(next)
			}
		})
		if (trackState) {
			setVisible(visibleRef.current)
		}
		sharedObserver().observe(element)
		return () => {
			sharedObserver().unobserve(element)
			listeners.delete(element)
		}
	}, [trackState])

	return { elementRef, visibleRef, visible }
}
