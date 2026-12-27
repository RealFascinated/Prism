import type { DataPanel, RowPanel } from "@/lib/dashboard/dashboards"

export function dataPanel(
	id: string,
	grid: DataPanel["grid"],
	type: DataPanel["type"] = "stat"
): DataPanel {
	return {
		id,
		title: id,
		type,
		grid,
		query: { aggregation: "count", interval: "auto" },
	}
}

export function rowPanel(id: string, y: number, collapsed = false): RowPanel {
	return {
		id,
		title: id,
		type: "row",
		collapsed,
		grid: { x: 0, y, w: 24, h: 1 },
	}
}
