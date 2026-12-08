// Response shapes of the gateway API. Catalog: docs/services/catalog.md, analytics: docs/services/analytics.md#api.

export interface Building {
  id: string
  name: string
  address: string
}

export interface Kpis {
  rooms: number
  bookingsToday: number
  roomsOccupiedNow: number
  /** Fraction 0.0–1.0, or null when there are no resolved bookings. */
  noShowRate7d: number | null
}
