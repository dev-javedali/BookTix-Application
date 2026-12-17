# M04 — Seat selection and temporary holds

## Customer flow
A customer opens a future showtime and refreshes its seat inventory. Available seats can be selected; HELD, BOOKED and BLOCKED seats cannot. The customer may select up to 12 seats and request an eight-minute temporary hold. The response contains a hold ID, expiry timestamp, seat labels and server-calculated total. The owner may release an active hold.

## API contract
| Method | Endpoint | Access | Purpose |
|---|---|---|---|
| GET | /api/v1/showtimes/{id}/seats | Public | Refresh inventory and expire stale holds |
| POST | /api/v1/showtimes/{id}/holds | Customer | Hold 1–12 unique seats |
| DELETE | /api/v1/holds/{id} | Owning customer | Release an active hold |

POST body: `{"seatIds":[101,102]}`. The client cannot submit or override seat prices. The server reads the showtime price and calculates the total.

## Integrity and security
- A transaction locks the screening row, serializing hold attempts for the same showtime.
- Requested inventory rows are locked and rechecked before hold lines are inserted.
- Existing partial unique indexes on active hold lines and active booking seats provide a final database guard.
- Existing composite foreign keys bind hold lines to their screening, screen and seat.
- Hold creation and release require a customer session; release is scoped to the owning customer.
- Expiry is evaluated against database time. Stale active hold lines are released and inventory returns to AVAILABLE when inventory is next read or a new hold is attempted.
- Existing CSRF protection and server-managed sessions remain enabled.
- The UI shows a screen guide and distinct available, selected, held, booked and blocked states.

## Verification
Integration tests cover exclusive holds, release, duplicate IDs, the 12-seat limit and expiry cleanup. CI runs the established PostgreSQL-backed Maven verification and frontend lint/build jobs.

## Scope boundary
A hold is not a booking or a ticket. Checkout, payment, hold-to-booking conversion, QR ticket issuance and booking history remain outside M04 and are delivered by later modules.
