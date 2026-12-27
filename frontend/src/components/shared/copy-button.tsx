import { CheckIcon, CopyIcon } from "lucide-react"
import { useState } from "react"
import { toast } from "sonner"
import { Button } from "@/components/ui/button"

type CopyButtonProps = {
	text: string
	label?: string
	size?: "xs" | "sm" | "default"
}

export function CopyButton({
	text,
	label = "Copy",
	size = "sm",
}: CopyButtonProps) {
	const [copied, setCopied] = useState(false)

	return (
		<Button
			type="button"
			variant="outline"
			size={size}
			onClick={async () => {
				try {
					await navigator.clipboard.writeText(text)
					setCopied(true)
					setTimeout(() => setCopied(false), 2000)
				} catch {
					toast.error("Could not copy. Select the text and copy it by hand.")
				}
			}}
		>
			{copied ? <CheckIcon /> : <CopyIcon />}
			{copied ? "Copied" : label}
		</Button>
	)
}
