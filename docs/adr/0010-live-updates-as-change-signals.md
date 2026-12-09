---
status: accepted
---

# Live dashboard updates are change signals over SSE; the data still comes from REST

The assignment's third extension asks for live dashboard updates through WebSocket or Server-Sent Events. analytics-service serves one SSE stream that says which kind of data changed (rooms, bookings, occupancy) and carries no data. The dashboard then reloads the widgets that show that kind, through the REST endpoints it already uses. While the stream is connected, the full poll slows down to a safety net; without the stream the dashboard polls as before, so the extension can fail or be switched off without touching the required demo. Details: [live-updates](../services/live-updates.md).

## Considered options

- **WebSocket.** The dashboard only receives, so a two-way channel buys nothing. It would add a WebSocket dependency to the gateway, upgrade handling to Nginx and hand-written reconnects. SSE is a plain `GET`: it passes the existing analytics route and stays public under [ADR 0007](./0007-auth-at-the-gateway.md).
- **Data in the stream.** The KPI tiles and the three charts are computed by SQL for one building filter at request time. Pushing them means a filter per connection and a recomputation for every connected filter on every change: the same work as a reload, plus a second contract. Analytics also lacks the data of two elements: Recent Bookings needs title and organizer from booking, and buildings have no event at all. Every widget would get its data in two ways.
- **Only occupancy rows in the stream.** A reading is a plain fact per room, so it would fit. But "rooms occupied now" still needs a request, so it saves one request per reading interval and costs a second way to draw the list.
- **The stream from the gateway or from a new service.** The gateway would become a Kafka consumer instead of a router. A new service would consume three topics for no data of its own. Analytics already consumes all three.
- **One generic signal and a full reload.** Simpler, but it reloads the 7-day charts every 5 s for a reading that moves them by seconds.
- **The 5 s poll unchanged beside the stream.** Never staler than today, but the stream would only shorten a delay. The assignment names SSE as the alternative to polling.

## Consequences

- A signal is a hint, not a fact. A lost or needless one is harmless, because the next full round corrects the screen. There are no event ids and no replay.
- Signals exist only for what analytics consumes. The building list changes without a signal and reloads with full rounds only.
- A widget that reads from booking or catalog reloads on a signal from analytics. That is safe: those services commit before they publish, so the data is there before analytics can signal it.
- Figures that change only because time passes (a reading going stale, the day changing) can be up to `DASHBOARD_LIVE_REFRESH_INTERVAL` old while the stream is connected. The same holds for every figure if a connected stream sends no signals; `LIVE_UPDATES_ENABLED=false` is the way out.
- Open streams live in the memory of the one analytics instance ([architecture](../architecture.md#cross-cutting-conventions)). Each one keeps a connection open through Nginx, the gateway and analytics for as long as its tab is open, and browsers allow about six connections per host over HTTP/1.1. Fine for a few dashboard tabs, not for hundreds of clients.
