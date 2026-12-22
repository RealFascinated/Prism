import type * as React from "react"
import { useRef } from "react"
import { cn } from "cn"
import { scrollEdgeFadeStyle, useScrollEdges } from "@/hooks/use-scroll-edges"

/**
 * A table in a horizontal scroll container. The edge with hidden columns fades out, and the
 * container takes keyboard focus only while it overflows, so the columns stay reachable from the
 * keyboard.
 *
 * @param props the table attributes, plus `containerClassName` for the scroll container
 */
function Table({
	className,
	containerClassName,
	...props
}: React.ComponentProps<"table"> & { containerClassName?: string }) {
	const containerRef = useRef<HTMLDivElement>(null)
	const edges = useScrollEdges(containerRef)
	const overflowing = edges.start || edges.end
	return (
		<div
			ref={containerRef}
			data-slot="table-container"
			tabIndex={overflowing ? 0 : undefined}
			style={scrollEdgeFadeStyle(edges)}
			className={cn(
				"relative w-full overflow-x-auto focus-visible:outline-2 focus-visible:outline-ring",
				containerClassName
			)}
		>
			<table
				data-slot="table"
				className={cn("w-full caption-bottom text-sm", className)}
				{...props}
			/>
		</div>
	)
}

function TableHeader({ className, ...props }: React.ComponentProps<"thead">) {
	return (
		<thead
			data-slot="table-header"
			className={cn("[&_tr]:border-b", className)}
			{...props}
		/>
	)
}

function TableBody({ className, ...props }: React.ComponentProps<"tbody">) {
	return (
		<tbody
			data-slot="table-body"
			className={cn("[&_tr:last-child]:border-0", className)}
			{...props}
		/>
	)
}

function TableRow({ className, ...props }: React.ComponentProps<"tr">) {
	return (
		<tr
			data-slot="table-row"
			className={cn(
				"border-b transition-colors [&.cursor-pointer:hover]:bg-muted/50",
				className
			)}
			{...props}
		/>
	)
}

function TableHead({ className, ...props }: React.ComponentProps<"th">) {
	return (
		<th
			data-slot="table-head"
			className={cn(
				"h-9 px-3 text-left align-middle text-xs font-medium whitespace-nowrap text-muted-foreground",
				className
			)}
			{...props}
		/>
	)
}

function TableCell({ className, ...props }: React.ComponentProps<"td">) {
	return (
		<td
			data-slot="table-cell"
			className={cn("px-3 py-2 align-middle whitespace-nowrap", className)}
			{...props}
		/>
	)
}

export { Table, TableHeader, TableBody, TableRow, TableHead, TableCell }
