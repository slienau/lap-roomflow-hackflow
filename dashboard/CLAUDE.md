# dashboard

Vite + plain TypeScript SPA, served by Nginx. Work package: [`docs/services/dashboard.md`](../docs/services/dashboard.md).

- Install: `npm ci`
- Develop: `npm run dev` (proxies `/api` to the gateway at `localhost:8000`, so run the stack with `docker compose up -d`)
- Build: `npm run build` (type-check with `tsc`, then `vite build` into `dist/`)
- Run in the stack: `docker compose up --build -d dashboard`, open `http://localhost:8080`

The SPA only calls relative `/api/...` URLs. In the container, Nginx proxies `/api/` to `${GATEWAY_URL}` (default `http://gateway:8080`): `nginx/default.conf.template` is rendered by the official nginx image's template mechanism (envsubst at start), so the target is never hard-coded.
