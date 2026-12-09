import { DownloadIcon } from "lucide-react"
import { CopyButton } from "@/components/copy-button"
import { Button } from "@/components/ui/button"
import {
	recoveryCodesFileName,
	recoveryCodesFileText,
	recoveryCodesText,
} from "@/lib/two-factor"

function downloadCodes(codes: string[]) {
	const url = URL.createObjectURL(
		new Blob([recoveryCodesFileText(codes)], { type: "text/plain" })
	)
	const link = document.createElement("a")
	link.href = url
	link.download = recoveryCodesFileName
	link.click()
	URL.revokeObjectURL(url)
}

export function RecoveryCodes({ codes }: { codes: string[] }) {
	return (
		<div className="flex flex-col gap-3">
			<ul className="grid grid-cols-2 gap-x-4 gap-y-1 rounded-md border bg-muted/40 p-3 font-mono text-[13px]">
				{codes.map((code) => (
					<li key={code}>{code}</li>
				))}
			</ul>
			<div className="flex gap-2">
				<CopyButton text={recoveryCodesText(codes)} label="Copy" />
				<Button
					type="button"
					variant="outline"
					size="sm"
					onClick={() => downloadCodes(codes)}
				>
					<DownloadIcon />
					Download
				</Button>
			</div>
		</div>
	)
}
