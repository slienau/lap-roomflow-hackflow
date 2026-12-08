---
status: proposed
---

# Authentication happens only at the gateway, and reads are public

Keycloak issues JWTs; the gateway validates them and enforces roles (`admin` for catalog writes, `user` or `admin` for booking writes). All `GET` requests stay public, so the dashboard needs no login flow, and services trust the gateway because they are not reachable from the host. `AUTH_ENABLED=false` switches the checks off, so the optional extension can never break the required demo.

## Consequences

Services cannot tell who the caller is. If "users may only cancel their own bookings" is wanted later, the gateway must forward the token or a user header and Booking must check it.
