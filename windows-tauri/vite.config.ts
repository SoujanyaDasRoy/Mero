import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

// WebView2 is always a current Chromium, so nothing is compiled down for old browsers.
export default defineConfig({ plugins: [react()], clearScreen: false, server: { port: 5173, strictPort: true }, build: { target: "chrome140" } });
