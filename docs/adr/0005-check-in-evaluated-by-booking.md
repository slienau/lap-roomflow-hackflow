---
status: accepted
---

# Check-in and no-show are decided by the Booking service

Booking consumes `sensors.occupancy` and sets `CHECKED_IN` when a reading with at least one person falls inside the check-in window `[start, min(start + CHECKIN_WINDOW, end))`; a scheduler sets `NO_SHOW` once the window has passed without one and the consumer has processed a reading of that room at or after the window's end (or `NO_SHOW_GRACE` has passed without any reading), so consumer lag never produces a false no-show unless the consumer lags more than `NO_SHOW_GRACE` behind. Booking owns the booking status, so it must own these transitions; Analytics only observes the resulting events. The window length is configurable (`CHECKIN_WINDOW`, default `PT15M`) so the live demo can use one minute instead of waiting 15.
