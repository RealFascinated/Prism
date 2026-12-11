/**
 * The only runtime import of ECharts, registering just the parts the charts use.
 * Always load it with `loadEcharts` so it stays in its own lazy chunk.
 */
import { BarChart, LineChart, PieChart } from "echarts/charts"
import {
	GridComponent,
	LegendComponent,
	TooltipComponent,
} from "echarts/components"
import { connect, disconnect, helper, init, use } from "echarts/core"
import { CanvasRenderer } from "echarts/renderers"

use([
	LineChart,
	BarChart,
	PieChart,
	GridComponent,
	TooltipComponent,
	LegendComponent,
	CanvasRenderer,
])

export { connect, disconnect, helper, init }
