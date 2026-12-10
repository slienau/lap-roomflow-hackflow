# Work package: notification-service (extension)

**Owner:** Person 3 (Niladri) · **Folder:** `./notification` · **Database:** `notification-db` · **Mail UI:** MailHog at http://localhost:8025 · **Starts:** as soon as the issues it depends on are closed ([PLAN.md](../PLAN.md#extensions))

`notification-service`, `notification-db` and `mailhog` are added to `docker-compose.yml` when this package starts.

## Responsibility

Consumes `bookings.events` (consumer group `notification-service`) and sends e-mails to the booking's `organizer` through the local MailHog SMTP server. No REST API besides actuator health.

| Event | E-mail |
|---|---|
| `BOOKING_CREATED` | "Booking confirmed": room, title, start/end in `CAMPUS_TIMEZONE`. |
| `BOOKING_NO_SHOW` | "No-show warning": the room was released because nobody showed up. |
| `BOOKING_CANCELLED` with `reason = ROOM_DELETED` (optional) | "Your booking was cancelled because the room was removed." |

Room names are not part of booking events. Either keep a small room-name replica from `catalog.rooms` (one more consumer, same pattern) or show only the room id. Proposal: replica, it makes the e-mails readable in the demo.

## Rules

- Same consumer rules as every service ([`events.md`](../events.md#consumer-rules)). Order inside one transaction: insert `processed_event` → send mail → commit. A redelivered event hits the primary key and sends nothing. If sending fails, the transaction rolls back and the record is retried, then dead-lettered. Only a crash between "mail sent" and "commit" can duplicate a mail; that is accepted.
- Events of bookings whose title ends with ` [history]` and whose `timestamp` lies before today (UTC) are the seeded demo history ([booking.md](./booking.md#demo-history)): they happened days ago, so they get no mail. A live booking a user titles that way still gets its mails, because its events carry the time they happen, also a no-show decided at the booking's end. Only if notification were down across midnight would a live `[history]` booking's events from the day before get no mail. They are still recorded in `processed_event` like any other event, and logged as ignored.
- SMTP host/port from env (`SPRING_MAIL_HOST=mailhog`, `SPRING_MAIL_PORT=1025`).

## Acceptance criteria

- [x] Creating a booking shows a confirmation mail in MailHog within a few seconds.
- [x] A no-show produces a warning mail.
- [x] Restarting notification-service sends no duplicate mails and catches up on missed events.
