import type { ECharts } from "echarts/core"
import type { EchartsModule } from "@/lib/charts/chart-lifecycle"

/** The tooltip registry's `locateItem` for charts whose items are found by hit testing. */
export function hoveredItemLocator(chart: ECharts, echarts: EchartsModule) {
	return ({ x, y }: { x: number; y: number }) => {
		const target = chart.getZr().findHover(x, y)?.target
		const data = target ? echarts.helper.getECData(target) : undefined
		return data?.seriesIndex == null || data.dataIndex == null
			? undefined
			: { seriesIndex: data.seriesIndex, dataIndex: data.dataIndex }
	}
}
