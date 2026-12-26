import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";
import { loadEnv } from "vite";

const { API_PROXY_TARGET } = loadEnv("development", ".", "API_");

export default defineConfig({
  plugins: [react()],
  server: {
    // Same-origin API calls let other devices on the network use the site. Keeping the original
    // Host header lets the backend recognise them as same-origin and still refuse other sites.
    proxy: { "/api": { target: API_PROXY_TARGET || "http://localhost:8080", changeOrigin: false } },
  },
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.tsx"],
    setupFiles: ["./src/testSetup.ts"],
    pool: "threads",
    maxWorkers: 1,
  },
});
