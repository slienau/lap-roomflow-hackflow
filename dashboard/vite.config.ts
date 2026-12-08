import { defineConfig } from 'vite'

// In development, `npm run dev` proxies /api to the gateway on the host (port 8000),
// mirroring what Nginx does in the container. The SPA always calls relative /api/... URLs.
export default defineConfig({
  server: {
    proxy: {
      '/api': 'http://localhost:8000',
    },
  },
})
