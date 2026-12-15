/**
 * The only runtime import of ECharts, registering just the parts the charts use.
 * Always load it with `loadEcharts` so it stays in its own lazy chunk.
 */
import { BarChart, HeatmapChart, LineChart, PieChart } from "echarts/charts"
import {
	GridComponent,
	LegendComponent,
	TooltipComponent,
	VisualMapComponent,
} from "echarts/components"
import { connect, disconnect, helper, init, use } from "echarts/core"
import { CanvasRenderer } from "echarts/renderers"

use([
	LineChart,
	BarChart,
	PieChart,
	HeatmapChart,
	GridComponent,
	TooltipComponent,
	LegendComponent,
	VisualMapComponent,
	CanvasRenderer,
])

export { connect, disconnect, helper, init }
