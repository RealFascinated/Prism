import { defineConfig } from "vite"
import { devtools } from "@tanstack/devtools-vite"
import { tanstackStart } from "@tanstack/react-start/plugin/vite"
import viteReact from "@vitejs/plugin-react"
import tailwindcss from "@tailwindcss/vite"

const devApiUrl = "http://localhost:8080"

const modulePath = (pattern: string) => new RegExp(`[\\\\/]${pattern}`)

/**
 * Rolldown puts every module shared by two lazy route chunks into the entry
 * chunk, which dragged the whole dashboard (grid, date picker, panels) into
 * the login and list pages. These groups give that code its own chunks, which
 * only load with the routes that use them. Dependencies are not pulled along
 * so a group never drags unrelated modules back in.
 */
const codeSplittingGroups = [
	{
		name: "grid-vendor",
		test: modulePath(
			"node_modules[\\\\/](react-grid-layout|react-draggable|react-resizable)[\\\\/]"
		),
	},
	{
		name: "date-vendor",
		test: modulePath(
			"node_modules[\\\\/](react-day-picker|date-fns|@date-fns)[\\\\/]"
		),
	},
	{
		name: "dashboard-ui",
		test: modulePath(
			"src[\\\\/](components[\\\\/](dashboard-|static-dashboard|time-series|pie-chart|panel-|time-range|refresh-control|variable-combobox|fit-text|legend|format-fields|display-fields|axis-|pie-fields|table-fields|threshold|series-name|filter-fields|source-picker|registry-inputs|add-panel|metric-detail)|lib[\\\\/](aggregations|metrics|formats|display|chart-|time-series|tooltip-layout|pie-|thresholds|stat|panel-|dashboard-(draft|responsive|settings)|bar-width|touch-gesture))"
		),
	},
].map((group) => ({ ...group, includeDependenciesRecursively: false }))

const config = defineConfig(({ command }) => {
	if (command === "serve") {
		process.env.PRISM_API_URL ??= devApiUrl
	}
	return {
		resolve: { tsconfigPaths: true },
		ssr: { noExternal: ["mcutils-js-api"] },
		server: {
			proxy: { "/api": process.env.PRISM_API_URL ?? devApiUrl },
		},
		build: {
			rolldownOptions: {
				output: { codeSplitting: { groups: codeSplittingGroups } },
			},
		},
		plugins: [devtools(), tailwindcss(), tanstackStart(), viteReact()],
	}
})

export default config
