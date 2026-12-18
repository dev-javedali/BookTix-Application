# M06 and M07 • Booking history, tickets and admission

Implements FR-04.01 through FR-04.05 on the existing M05 checkout and V1 ticket tables.
No schema migration is required.

## Configuration

Set BOOKTIX_TICKET_KEY to a persistent, high-entropy secret of at least 32 bytes
before issuing tickets. All instances must use the same value. For existing
installations the configured recovery-code pepper is the fallback, with a
ticket-specific HMAC input. Without a usable key, checkout fails closed.
Changing the effective key prevents reproducing earlier references. Retain it
until outstanding tickets expire or a key migration is implemented.
The backend needs a Java 21 runtime with java.desktop and system fonts for PDF output.

## Customer

Open Account → Booking history, expand a booking and select Show QR or
Download PDF for each seat. Refresh to see new usage or booking states.
Confirmed paid and zero-total seats receive one reference each in the checkout
transaction. Existing eligible M05 seats receive their first ticket on retrieval.
Reopening a used ticket preserves the same code and cannot grant another entry.

| Method and route under /api/v1 | Result |
| --- | --- |
| GET /account/bookings | Own bookings, one row per booking seat, newest first |
| GET /account/bookings/seats/{seat}/qr | Private PNG by booking seat ID |
| GET /account/bookings/seats/{seat}/pdf | Downloadable copy with the same QR |
| GET /admin/admission/branches/{branch} | Assigned branch screenings that have not ended |
| POST /admin/admission/{show} | Session and CSRF required. Send a JSON object with a code string |

## Branch staff

Open Account → Cinema management → Open workspace. Choose the working branch,
expand Ticket admission and select the screening. Use a keyboard-mode QR reader
configured to send Enter. Only a live response with data.accepted equal to true
authorizes entry. A successful HTTP response can carry a denial.

The server checks assignment, screening, active inventory, booking, payment
and ticket state. The ticket lock, usage update, scan record and audit event
share one transaction. Unknown codes produce only an audit event. Codes are
never stored in audit logs. Verification has no offline fallback. If the network
drops after submission, do not admit on an uncertain result. A committed scan
may have lost its response and a repeat will then show ALREADY_USED.

## Developer checks

Run the Spring Boot integration suite against an isolated PostgreSQL test
database and run the frontend build and source lint. CinemaIntegrationTests
decodes both image formats, checks ownership and legacy tickets, exercises
group checkout and stale copies, and races two independent scans.
