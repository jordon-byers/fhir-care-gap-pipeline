import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'
import { syntheaPlugin } from './server/syntheaPlugin.ts'

// The run inspector talks to services/prior-auth-service through this proxy,
// so the service needs no CORS configuration. Override with PRIOR_AUTH_URL.
const priorAuth = {
  '/api/prior-auth': { target: process.env.PRIOR_AUTH_URL ?? 'http://localhost:8085', changeOrigin: true },
}

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), syntheaPlugin()],
  server: { proxy: priorAuth },
  preview: { proxy: priorAuth },
})
