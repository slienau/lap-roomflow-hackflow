---
status: proposed
---

# Check-in and no-show are decided by the Booking service

Booking consumes `sensors.occupancy` and sets `CHECKED_IN` when a reading with at least one person falls inside the check-in window; a scheduler sets `NO_SHOW` once the window has passed without one. Booking owns the booking status, so it must own these transitions; Analytics only observes the resulting events. The window length is configurable (`CHECKIN_WINDOW`, default `PT15M`) so the live demo can use one minute instead of waiting 15.
