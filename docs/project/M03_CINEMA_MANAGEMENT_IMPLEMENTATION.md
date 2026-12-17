# M03 — Cinema management and scheduling

## Getting started

Apply migrations through the existing Spring Boot Flyway configuration. V4 adds a branch revision, local film descriptions and two invitation fields. V1 through V3 stay unchanged. Use the existing M01 Super Admin setup and M02 movie catalogue. A working M01 authenticator encryption key is required.

1. Sign in as Super Admin. Under Account, open Cinema management. Create a city, then a branch.
2. Issue an invitation and give the code privately to its recipient. The recipient opens Account, selects Administrator, expands Accept a Branch Admin invitation, sets a password and confirms the authenticator code. This does not sign them in.
3. As Super Admin, refresh the workspace, select the branch and assign the active administrator. Reassign moves one assignment atomically. Revoke removes one assignment. Deactivate ends account access across all branches.
4. As Branch Admin, open Cinema management. Create a screen, add seats and schedule an active movie. Prices are in PKR and the interface uses Pakistan time. Edit an upcoming show by expanding its row.
5. Open Movies and select the branch and day. Check the start, price, seats and branch-specific description. An unavailable branch disappears from public results.
6. Propose a deadline pair in minutes before showtime. For example, 60 minutes for cancellation and 15 for transfer closes cancellation first. A Super Admin reviews the pair under Policy history.

## Access and integrity

| Requirement | Implementation |
|---|---|
| FR-02.01, FR-02.04–06 | Public schedule, city, branch, date and title filters, availability counts, seat states and empty results |
| FR-07.01–04 | Current branch membership, local descriptions, screen and seat management, scheduled prices and duration-based end times |
| FR-07.06, FR-08.04 | Paired versioned proposals, approval or rejection and audit events |
| FR-08.02–03, FR-08.06 | Super Admin city, branch, invitation and staff controls with server-side authorization |

GET /api/v1/showtimes takes date (YYYY-MM-DD), optional movie and optional branch. GET /api/v1/showtimes/{id}/seats returns labels, types and states without customer details.

GET /api/v1/admin/cinema lists the current scope. GET /api/v1/admin/cinema/{branch} supplies the revision for writes. Branch changes lock the branch, validate the assignment and reject stale revisions. Reassignment locks both branches in ID order. Use the existing CSRF header for mutations.

The PostgreSQL exclusion constraint rejects overlapping shows. Back-to-back shows are valid. Rescheduling locks inventory and rejects holds, booked seats and existing booking history. A film with live or upcoming screenings retains its duration. A branch description never changes the global movie.

## Implementation choices and boundaries

- Invitations use a single-use random code shared manually. Only its digest is stored. The 24-hour expiry is an implementation default. Reissuing invalidates the previous code. No email service is configured.
- A seat label describes the physical location. Blocking changes current and upcoming inventory for that physical seat. Held or booked seats are protected. Historical shows retain their records.
- The public seat preview is read-only. Later booking operations must recheck availability and branch status at write time.
- Only approved, effective policy pairs may be consumed by future booking workflows. Historical policy application, refund deductions and rounding remain open. No refund or checkout logic is added.
- The approved SRS and SDD and the QA repository are unchanged.

## Verification

Run Maven clean verify from backend using the test profile database booktix_b06_test. Run npm ci, npm run lint and npm run build from frontend. CinemaIntegrationTests covers the HTTP and service paths, role and CSRF checks, reassignment, invitation replay, seat protection, adjacent and overlapping shows, stale edits, branch availability and policy review.
