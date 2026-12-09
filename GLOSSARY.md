# RoomFlow

RoomFlow manages a university campus's rooms and their bookings, and compares what was booked with how rooms were actually used.

## Catalog

**Building**:
A physical campus building that contains rooms.

**Room**:
A bookable space inside exactly one building, with a fixed capacity, a room type, and a list of equipment.
_Avoid_: Space, venue, resource

**Room type**:
The kind of room: lecture, lab, or meeting.

**Capacity**:
The maximum number of people a room may hold. A booking may never expect more attendees than this.

## Booking

**Booking**:
A reservation of one room for a time interval by an organizer, with an expected number of attendees.
_Avoid_: Reservation, appointment, event (reserved for messaging)

**Organizer**:
The person responsible for a booking, identified by their e-mail address.
_Avoid_: Owner, user, booker

**Active booking**:
A booking that is confirmed or checked in. Only active bookings block a room.

**Overlap**:
Two bookings of the same room whose intervals intersect. Intervals include their start and exclude their end, so back-to-back bookings do not overlap.
_Avoid_: Collision, double booking

**Confirmed**:
The status of a booking that was accepted and has not yet been resolved by occupancy or cancelled.

**Check-in window**:
The period starting at a booking's start (15 minutes by default, but never past the booking's end) in which observed occupancy turns the booking into checked in.

**Checked in**:
The status of a booking whose room reported at least one person during its check-in window.

**No-show**:
The status of a booking whose check-in window passed without any person reported in the room.

**Cancellation**:
Ending a booking before it is used, either by the organizer or because its room was deleted. A cancelled booking still exists and is still counted as created.
_Avoid_: Deletion (for bookings)

## Occupancy

**Occupancy reading**:
A sensor's report of how many people were in a room at a given moment.
_Avoid_: Measurement, sample, sensor event

**Occupied**:
A room whose most recent occupancy reading reports at least one person. For the current state (Rooms Occupied Now, Live Occupancy) that reading must also be younger than `3 × SIMULATOR_INTERVAL`; an older one means No Signal.

**No Signal**:
A room whose latest occupancy reading is at least `3 × SIMULATOR_INTERVAL` old, or that has no reading yet. Its current state is unknown, so it is neither occupied nor free.

**Booked hours**:
The total duration of non-cancelled bookings of a room within a period.

**Used hours**:
The total time within a period during which a room was occupied, booked or not.

**Utilisation**:
The share of a room's booked time during which the room was actually occupied.
_Avoid_: Usage rate, occupancy rate

**Booked but unused hours**:
The part of a room's booked hours during which the room was not occupied: booked hours × (1 − utilisation). Occupancy outside bookings does not reduce it.

**No-show rate**:
The share of resolved bookings (checked in or no-show) that ended as no-show.

## Live updates

**Change signal**:
A notice on the dashboard's live stream that one kind of data (rooms, bookings or occupancy) has changed. It carries no data; the dashboard reloads what it shows.
_Avoid_: Event (reserved for messaging), notification (reserved for e-mails), push message
