import { defineConfig } from "vite"
import { devtools } from "@tanstack/devtools-vite"
import { tanstackStart } from "@tanstack/react-start/plugin/vite"
import viteReact from "@vitejs/plugin-react"
import tailwindcss from "@tailwindcss/vite"

const devApiUrl = "http://localhost:8080"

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
		plugins: [devtools(), tailwindcss(), tanstackStart(), viteReact()],
	}
})

export default config
