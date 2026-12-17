import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// In development the dashboard talks to a gateway on :8080 (or nginx from docker compose).
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/admin': 'http://localhost:8080',
      '/api': 'http://localhost:8080',
    },
  },
})
