import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'
import { syntheaPlugin } from './server/syntheaPlugin.ts'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), syntheaPlugin()],
})
