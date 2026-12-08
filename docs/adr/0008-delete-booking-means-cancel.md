---
status: proposed
---

# DELETE on a booking cancels it instead of removing it

`DELETE /bookings/{id}` sets the status to `CANCELLED` and publishes `BOOKING_CANCELLED`; the record stays and `GET /bookings/{id}` still returns it. Hard deletion would erase history that Analytics and the demo rely on (bookings per day counts created bookings, cancelled ones included), and the spec's status model already has `CANCELLED` for this purpose.
