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

## Implementation progress
- Backend now uses a 10-minute constant and computes the effective expiry from PostgreSQL time, capped by screening start.
- Added owner-scoped `PUT /api/v1/holds/{holdId}` replacement. It validates the complete new set before changing inventory and retains the same hold ID and expiry.
- Expiry cleanup releases active lines and seats at hold expiry or screening start.
- Public inventory keeps inactive seats visible with a `BLOCKED` state so customers can understand seat availability; create and replacement reject inactive seats.
- Customer seat picker now supports replacing a hold, retaining the deadline and showing a countdown based on the server expiry.
- Added regression tests for 10-minute expiry, replacement success, replacement conflict rollback, early show-start cutoff, show-start release, blocked-seat visibility and hold rejection, and HTTP replacement.

## Baseline findings before M05
The existing `SeatHoldService` uses `HOLD_MINUTES = 8`, computes expiry from the application clock, does not cap expiry at show start, and exposes no replacement operation. Existing M04 integration tests assert an eight-minute deadline. These gaps are the reason for M05 and are being corrected on the feature branch.

## API contract delta
| Method | Endpoint | Access | Purpose |
|---|---|---|---|
| PUT | `/api/v1/holds/{holdId}` | Owning customer | Atomically replace the seat set on an active hold without changing its deadline |

Request body remains `{"seatIds":[...]}`. The response returns the same hold ID, original expiry timestamp, server-calculated total, current seat labels and seat IDs.

## Integrity invariants
- All seat IDs are unique, positive, active, belong to the screening's screen and exist in screening inventory.
- A replacement is all-or-nothing. Invalid/conflicting replacement leaves the old hold and inventory unchanged.
- A successful replacement retains the original `created_at`, `expires_at` and `hold_id`.
- Deadline uses PostgreSQL time, not client time or application host clock.
- Effective deadline is `LEAST(created_at + 600 seconds, screening.starts_at)`.
- When expiry cleanup runs on inventory refresh, create, replace or release, a hold at/after its deadline or screening start becomes EXPIRED, its lines become RELEASED and its seats become AVAILABLE.
- A hold is never created or replaced at/after screening start.
- The customer cannot modify another customer's hold.
- A transaction rollback restores all old inventory/hold lines if any replacement step fails.

## Verification
- Added backend integration tests for ten-minute expiry, show-start cutoff, replacement success, replacement conflict rollback, inactive-seat rejection and HTTP replacement. Exact 599/600/601 boundary coverage and measured performance remain additional QA acceptance work.
- API: customer-only access, CSRF, request validation and safe status codes.
- Frontend: visible countdown and replacement selection; timer remains tied to the server expiry and never resets after replacement.
- Intermediate CI [50181480784](https://github.com/dev-javedali/BookTix-Application/actions/runs/50181480784) passed 71 backend tests and frontend lint/build at commit `b349eb1c44a98adb0ead21565bc5527941c87d5d`. Later inactive-seat and HTTP endpoint tests are included in a newer candidate run; see QA status report.

## Out of scope
Checkout/payment conversion, booking history, QR/PDF tickets and admission belong to the subsequent checkout/admission milestones. No payment behavior is added here.
