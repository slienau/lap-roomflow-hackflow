# Work package: notification-service (extension)

**Owner:** Person 3 (Niladri) · **Folder:** `./notification` · **Database:** `notification-db` · **Mail UI:** MailHog at http://localhost:8025 · **Starts:** after M2, once every required acceptance criterion is green ([PLAN.md](../PLAN.md))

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
- SMTP host/port from env (`SPRING_MAIL_HOST=mailhog`, `SPRING_MAIL_PORT=1025`).

## Acceptance criteria

- [ ] Creating a booking shows a confirmation mail in MailHog within a few seconds.
- [ ] A no-show produces a warning mail.
- [ ] Restarting notification-service sends no duplicate mails and catches up on missed events.
