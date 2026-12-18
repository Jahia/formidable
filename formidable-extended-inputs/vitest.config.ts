import path from "node:path";
import { defineConfig } from "vitest/config";

// Standalone config: vitest must not pick up vite.config.mjs and its Jahia plugin.
export default defineConfig({
  resolve: {
    alias: { "~": path.resolve("./src") },
  },
  test: {
    include: ["src/**/*.test.ts"],
    environment: "node",
  },
});
