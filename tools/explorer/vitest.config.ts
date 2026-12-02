import { defineConfig } from 'vitest/config'

// Separate from vite.config.ts so tests never start the Synthea data plugin
// (which would parse the whole output directory).
export default defineConfig({
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
})
