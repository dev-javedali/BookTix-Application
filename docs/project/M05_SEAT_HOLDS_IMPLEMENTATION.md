# M05 — Seat Holds and Inventory Integrity

## Milestone baseline
- DEV branch: `feature/seat-holds`
- QA branch: `qa/seat-holds`
- Base DEV revision: `3be08c52bb3ba5a8c83967a50e676a34df4c8045`
- Requirements: approved SRS v1.3 FR-03.01–FR-03.03 and RTM M05 rows.
- This milestone follows the implemented M04 seat-selection/temporary-hold foundation. The older workflow's M04 catalogue/M05 seat-holds numbering is retained for this milestone record; the current application repository labels the existing seat-selection foundation M04.

## Scope
1. Validate every requested seat belongs to the selected screening and its screen, is active and available, and reserve the entire requested set or none.
2. Set one server-authoritative deadline at first hold: 600 seconds (10 minutes), capped by the screening start time.
3. Support replacement of a customer's active held-seat set. Validate the full replacement before mutating inventory. Preserve the original hold ID and deadline; replacement must never extend the hold.
4. Release unconfirmed seats at the earlier of the 600-second deadline or screening start. At or after screening start, reject hold creation/replacement/checkout.
5. Preserve owner scoping, CSRF, database transaction boundaries, screening-row serialization, inventory row locks and database uniqueness constraints.

## Confirmed gap in current implementation
The existing `SeatHoldService` uses `HOLD_MINUTES = 8`, computes expiry from the application clock, does not cap expiry at show start, and exposes no replacement operation. Existing M04 integration tests assert an eight-minute deadline. M05 will correct these gaps against the approved 600-second requirement.

## Proposed API delta
| Method | Endpoint | Access | Purpose |
|---|---|---|---|
| PUT | `/api/v1/holds/{holdId}` | Owning customer | Atomically replace the seat set on an active hold without changing its deadline |

Request body remains `{"seatIds":[...]}`. The response returns the same hold ID, original expiry timestamp, server-calculated total and current seat labels.

## Integrity invariants
- All seat IDs are unique, positive, active, belong to the screening's screen and exist in screening inventory.
- A replacement is all-or-nothing. Invalid/conflicting replacement leaves the old hold and inventory unchanged.
- A successful replacement retains the original `created_at`, `expires_at` and `hold_id`.
- Deadline uses PostgreSQL time, not client time or application host clock.
- Effective deadline is `LEAST(created_at + 600 seconds, screening.starts_at)`.
- At the deadline boundary (`now() >= expires_at`) or screening start, active hold and lines become EXPIRED/RELEASED and seats become AVAILABLE.
- A hold is never created or replaced at/after screening start.
- The customer cannot modify another customer's hold.
- A transaction rollback restores all old inventory/hold lines if any replacement step fails.

## Verification
- Backend: PostgreSQL integration tests for 599/600/601 seconds, show-start cutoff, replacement success, replacement conflict rollback, ownership, duplicate/foreign/inactive seat rejection and concurrent contention.
- API: customer-only access, CSRF, request validation and safe status codes.
- Frontend: visible 10-minute countdown and replacement selection; timer remains tied to the server expiry and never resets after replacement.
- CI: `./mvnw -B clean verify`, frontend lint and build.

## Out of scope
Checkout/payment conversion, booking history, QR/PDF tickets and admission belong to the subsequent checkout/admission milestones. No payment behavior is added here.
