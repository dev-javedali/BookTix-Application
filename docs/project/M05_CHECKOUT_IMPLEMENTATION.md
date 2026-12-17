# M05 • Booking and simulated payment

A customer reviews the film, show, seats, total, city and branch in the seat picker.
The customer must confirm the location before choosing a simulator outcome.
BookTix collects no card details and contacts no payment provider.

## API

Send POST /api/v1/holds/{id}/checkout with an active customer session, CSRF token
and Idempotency-Key. The JSON body contains branchId and simulation (APPROVE or DECLINE).
The server uses the held seat prices in PKR. It ignores the current screening price.
A completed request returns HTTP 200 with bookingId, total and currency in data.
A null bookingId indicates a recorded decline.

| Scenario | Result |
| --- | --- |
| Same customer, key and payload | Replay the recorded outcome, even after expiry |
| Same key with different hold, branch or outcome | 409 conflict |
| Unknown or another customer's hold | 404 |
| Expired, released, converted, changed inventory or show started | 409 conflict |
| No effective approved cancellation policy | 409 until the branch policy is approved |

## Transaction and recovery

The customer account lock serializes attempts by the same buyer. The screening lock
coordinates checkout with M04 creation and release. The transaction locks the hold
and inventory, checks all active claims and snapshots the approved cancellation
cutoff. A final conditional conversion uses the database clock. A late result rolls
back the booking, seats, payment, ledger entry, outbox event and command together.
V6 enforces one booking per hold. Free shows create no positive payment or ledger row.

A decline records a command result without changing the eight-minute M04 hold.
The screening start always takes precedence. An explicit retry gets a new key.
The browser stores the hold and interrupted attempt in session storage by customer
and show. Reopen the same show in the same tab and retry with the original key
if a response was lost. The BOOKING_CONFIRMED event carries the booking ID.
QR/PDF issuance, admission and booking history remain separate work.

## Verification

Run the backend test suite on an isolated PostgreSQL 17 database and run npm ci,
npm run lint and npm run build in frontend. CinemaIntegrationTests exercises
FR-03.04–06, including concurrent keys, ownership, HTTP replay, CSRF, decline,
price changes, availability, policy approval, expiry and show start.

For a manual check, approve a branch policy and schedule a future show. Hold a seat,
confirm the city and branch, simulate a decline, then confirm before expiry.
Verify the booking reference, refresh the seat map and check that the seat is booked.
