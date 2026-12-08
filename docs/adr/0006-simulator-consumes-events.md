---
status: accepted
---

# The sensor simulator learns rooms and bookings from events

The spec's diagram shows the simulator only publishing, but plausible readings ("close to expectedAttendees during bookings") require knowing rooms and bookings. The simulator consumes `catalog.rooms` and `bookings.events`, keeps them in memory, and re-reads both topics from the beginning on every start. Polling the REST API through the gateway was rejected: it would make the simulator depend on the gateway and on auth, and the spec reserves the synchronous path for the dashboard and API clients.
