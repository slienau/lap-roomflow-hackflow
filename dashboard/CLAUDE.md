# dashboard

Vite + plain TypeScript SPA, served by Nginx. Work package: [`docs/services/dashboard.md`](../docs/services/dashboard.md).

- Install: `npm ci`
- Develop: `npm run dev` (proxies `/api` to the gateway at `localhost:8000`, so run the stack with `docker compose up -d`)
- Develop without a backend: `npm run dev:mock` (answers API calls from `mock/*.json`; `sessionStorage.setItem('mockFail', 'analytics')` in the browser console simulates an outage (also `'catalog'` or `'booking'`), `removeItem` ends it)
- Build: `npm run build` (type-check with `tsc`, then `vite build` into `dist/`)
- Run in the stack: `docker compose up --build -d dashboard`, open `http://localhost:8080`

The SPA only calls relative `/api/...` URLs. In the container, Nginx proxies `/api/` to `${GATEWAY_URL}` (default `http://gateway:8080`): `nginx/default.conf.template` is rendered by the official nginx image's template mechanism (envsubst at start), so the target is never hard-coded. The upstream sits in a variable with `resolver 127.0.0.11`, so Nginx re-resolves the gateway at request time; keep it that way, or a recreated gateway container leaves the dashboard proxying to a dead IP.

Refresh interval, time zone, simulator interval (the No Signal threshold is 3 × `SIMULATOR_INTERVAL`) and the live updates switch and interval come from the environment, never from TypeScript: Nginx serves them as `/config.json` (same template), and `vite.config.ts` serves the same document in development. A variable used in the template must have an `ENV` default in the Dockerfile, or Nginx fails to start with "unknown variable".

Structure: `src/poller.ts` runs one round at a time: a full round reloads every `Widget` and schedules the next one, a signal round reloads only the widgets that list that change signal in `signals` ([live updates](../docs/services/live-updates.md#dashboard-reacting-to-signals)). `src/live.ts` holds the one `EventSource` on `/api/analytics/stream`, closes it on any error and lets the next full round reopen it; Nginx has an unbuffered `location` for it; a widget fetches its own endpoint through `src/api.ts` and renders into its own card in `index.html`. Look and wording follow [`docs/design/`](../docs/design/README.md). Charts use Chart.js through `src/charts.ts` (registered parts, palette read from `style.css`, shared defaults); create a chart once and update its data in place on every poll.
