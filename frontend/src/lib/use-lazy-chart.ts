import type { ECharts } from "echarts/core"
import { type RefObject, useCallback, useEffect, useRef, useState } from "react"
import {
	type EchartsModule,
	registerChart,
	subscribeToTheme,
} from "@/lib/chart-lifecycle"

/** What a chart component supplies for one created ECharts instance. */
export type ChartSession = {
	chart: ECharts
	/** Applies the option for the current props. */
	update: () => void
	/** The container changed size; the component resizes the chart and re-applies what depends on the size. */
	resize: (width: number, height: number) => void
	dispose: () => void
}

/**
 * Creates the chart of `containerRef` lazily (see `registerChart`) and keeps it
 * current: `update` runs once after creation and whenever `inputs` change or the
 * theme does, but while the chart is far off screen it is deferred until the chart
 * comes back near, so scrolled-away panels cost nothing on a data refresh.
 *
 * @param createSession builds the chart inside the container; always the latest
 * closure is used
 * @param inputs everything the option is built from
 * @returns the chart once created, for effects that attach to it
 */
export function useLazyChart(
	containerRef: RefObject<HTMLDivElement | null>,
	createSession: (
		container: HTMLDivElement,
		echarts: EchartsModule
	) => ChartSession,
	inputs: readonly unknown[]
) {
	const [chart, setChart] = useState<ECharts>()
	const sessionRef = useRef<ChartSession | undefined>(undefined)
	const nearRef = useRef(false)
	const staleRef = useRef(false)
	const createSessionRef = useRef(createSession)
	useEffect(() => {
		createSessionRef.current = createSession
	})

	const refresh = useCallback(() => {
		const session = sessionRef.current
		if (!session) {
			return
		}
		if (nearRef.current) {
			session.update()
		} else {
			staleRef.current = true
		}
	}, [])

	useEffect(() => {
		const container = containerRef.current
		if (!container) {
			return
		}
		const unregister = registerChart({
			element: container,
			mount: (echarts) => {
				const session = createSessionRef.current(container, echarts)
				sessionRef.current = session
				nearRef.current = true
				session.update()
				setChart(session.chart)
			},
			resize: (width, height) => sessionRef.current?.resize(width, height),
			nearChanged: (near) => {
				nearRef.current = near
				if (near && staleRef.current) {
					staleRef.current = false
					sessionRef.current?.update()
				}
			},
		})
		const unsubscribeTheme = subscribeToTheme(refresh)
		return () => {
			unregister()
			unsubscribeTheme()
			sessionRef.current?.dispose()
			sessionRef.current = undefined
			nearRef.current = false
			staleRef.current = false
			setChart(undefined)
		}
	}, [containerRef, refresh])

	useEffect(refresh, inputs)

	return chart
}
