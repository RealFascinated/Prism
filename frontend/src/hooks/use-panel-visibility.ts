import { useEffect, useRef, useState } from "react"

const listeners = new WeakMap<Element, (visible: boolean) => void>()
let observer: IntersectionObserver | undefined

/** How far outside the viewport a panel counts as near it, so it has loaded by the time it scrolls in. */
const approachMargin = "300px"

function sharedObserver(): IntersectionObserver {
	observer ??= new IntersectionObserver(
		(entries) => {
			for (const entry of entries) {
				listeners.get(entry.target)?.(entry.isIntersecting)
			}
		},
		{ rootMargin: approachMargin }
	)
	return observer
}

/**
 * Tells a panel whether it is on screen or about to be, so it queries only then. Every panel shares one observer.
 * Without `IntersectionObserver` (tests) every panel counts as visible.
 *
 * @returns `elementRef` for the panel's root element, and `visible`, which is undefined until the observer's first
 * report
 */
export function usePanelVisibility() {
	const elementRef = useRef<HTMLElement>(null)
	const [visible, setVisible] = useState<boolean | undefined>(
		typeof IntersectionObserver === "undefined" ? true : undefined
	)

	useEffect(() => {
		const element = elementRef.current
		if (!element || typeof IntersectionObserver === "undefined") {
			return
		}
		listeners.set(element, setVisible)
		sharedObserver().observe(element)
		return () => {
			sharedObserver().unobserve(element)
			listeners.delete(element)
		}
	}, [])

	return { elementRef, visible }
}
