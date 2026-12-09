import { defineConfig, loadEnv, type Plugin } from 'vite'

// In the container Nginx serves /config.json from its environment (nginx/default.conf.template).
// In development this plugin serves the same document from the repository's .env or the shell
// environment, with the defaults of docker-compose.yml.
function runtimeConfig(env: Record<string, string>): Plugin {
  const body = JSON.stringify({
    campusTimezone: env.CAMPUS_TIMEZONE ?? 'Europe/Berlin',
    refreshInterval: env.DASHBOARD_REFRESH_INTERVAL ?? 'PT5S',
    simulatorInterval: env.SIMULATOR_INTERVAL ?? 'PT5S',
    // `npm run dev` proxies the stream like every /api path; `npm run dev:mock` never opens it (src/config.ts).
    liveUpdatesEnabled: env.LIVE_UPDATES_ENABLED ?? 'true',
    liveRefreshInterval: env.DASHBOARD_LIVE_REFRESH_INTERVAL ?? 'PT30S',
  })
  return {
    name: 'roomflow-runtime-config',
    configureServer(server) {
      server.middlewares.use('/config.json', (_request, response) => {
        response.setHeader('Content-Type', 'application/json')
        response.end(body)
      })
    },
  }
}

// `npm run dev` proxies /api to the gateway on the host (port 8000), mirroring what Nginx does in
// the container. The SPA always calls relative /api/... URLs.
export default defineConfig(({ mode }) => ({
  plugins: [runtimeConfig(loadEnv(mode, '..', ''))],
  server: {
    proxy: {
      '/api': 'http://localhost:8000',
    },
  },
}))
