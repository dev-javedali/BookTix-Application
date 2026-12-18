# BookTix Project Branch History

This document maintains the development branch history of BookTix.
It records branch purpose, commits, pull requests and integration status.

## Branch Register

| Branch | Purpose | Key Commit | Pull Request | Merge Commit | Status |
|---|---|---|---|---|---|
| main | Permanent stable project branch | - | - | 3b71f6d | Active |
| chore/project-setup | B05 - Project Setup and CI | 7720282 | #1 | 5ef1950 | Merged |
| docs/architecture-decisions | Architecture documentation and policy decisions | 6178fa4 | #2 | c028870 | Merged |
| feat/database-foundation | B06 - PostgreSQL Database Foundation | b722dbc | #3 | 4c88335 | Merged |
| feat/M01-identity-and-access | M01 - Identity and Access | bc85538 | #4 | 4c7a014 | Merged |
| feat/M02-movie-catalogue | M02 - Movie Catalogue Foundation | e938f4e | #5 | c40a61f | Merged |
| feat/M03-cinema-management | M03 - Cinema Management and Scheduling | dbdfed1 | #6 | c59f4f6 | Merged |
| feat/M04-seat-selection-and-holds | M04 - Seat Selection and Holds | a12834f | #7 | 1b0041c | Merged |
| feature/seat-holds | M05 - 10-minute seat holds, atomic replacement and show-start expiry | 6c76d03 | [#20](https://github.com/dev-javedali/BookTix-Application/pull/20) | 1c06058 | Merged |
| feat/M05-booking-and-simulated-payment | M05 - Booking and Simulated Payment Checkout | d6d58bf | #16 | 81fd852 | Merged |
| feat/M06-M07-booking-history-tickets-admission | M06-M07 - Booking History, QR/PDF Tickets and Admission | d8b0cd2 | #17 | 24ab224 | Merged |
| feat/M08-M11-booking-changes-support-reviews | M08-M11 - Booking Changes, City Transfer, Support and Reviews | 7df263e | #18 | 3b71f6d | Merged |
| feat/M12-M13-analytics-maintenance-recovery | M12-M13 - Operations, Analytics, Maintenance and Recovery | e0e965f | #19 | 67bd956 | Merged |

## Completed Branch Records

### B05 - Project Setup

- Branch: chore/project-setup
- Commit: 7720282
- Pull Request: #1
- Merge Commit: 5ef1950
- Target: main
- Status: Successfully merged
- Verification: Four CI checks passed.

### Architecture Decisions

- Branch: docs/architecture-decisions
- Latest commit: c5b04d5
- Pull Request: #2
- Merge Commit: c028870
- Target: main
- Status: Successfully merged
- Verification: Two CI checks passed.

### B06 - PostgreSQL Database Foundation

- Branch: feat/database-foundation
- Initial Commit: b722dbc
- CI Fix Commit: c73e3ee
- Pull Request: #3
- Merge Commit: 4c88335
- Target: main
- Status: Successfully merged
- Verification: Four GitHub Actions checks passed (Backend and Frontend, push and pull_request).
- Database: PostgreSQL 17 with Flyway V1 migration.
- Tests: 17 passed, 0 failures, 0 errors, 0 skipped.
- Documentation: Database Schema v1.0 and ERD v1.0.

### M01 - Identity and Access

- Branch: feat/M01-identity-and-access
- Feature Commit: bc85538 (`bc85538a120e5f6c77a587051956fd5eed127ef3`)
- Pull Request: #4
- Merge Commit: 4c7a014 (`4c7a0141acf40e0b5ef2202e33c0b8d1023ba5cb`)
- Target: main
- Merged: 2026-12-18
- Status: Successfully merged
- Verification: Four GitHub Actions checks passed: Backend Build and Tests and Frontend Build and Lint on both push and pull_request events.
- Tests: 28 passed, 0 failures, 0 errors, 0 skipped.
- Scope: Customer identity and sessions, administrator TOTP/recovery authentication, role and branch authorization, frontend account flows, and Flyway V2 session expiry metadata.

### M02 - Movie Catalogue Foundation

- Branch: feat/M02-movie-catalogue
- Feature Commit: e938f4e (`e938f4e8ed2bb38f9217fa2a382a5c3ef7abec68`)
- Pull Request: #5
- Merge Commit: c40a61f (`c40a61f4d1b9ed0bbb7a02112e3f1c1ac9ab9a65`)
- Target: main
- Merged: 2026-12-17
- Status: Successfully merged
- Verification: Four GitHub Actions checks passed: Backend Build and Tests and Frontend Build and Lint on both push and pull_request events.
- Tests: 37 passed, 0 failures, 0 errors.
- Scope: Public movie catalogue, search, filters, sorting, movie details, Super Admin catalogue management, validated poster uploads, and Flyway V3.
- Requirements: FR-02.02 and FR-02.03 implemented; cinema, screening, seat, review, moderation, and branch-scoped administration requirements deferred.

### M03 - Cinema Management and Scheduling

- Branch: feat/M03-cinema-management
- Feature commit: dbdfed169e89e8ba5862932376c57fc738a688ae
- Pull request: [#6](https://github.com/dev-javedali/BookTix-Application/pull/6)
- Merge commit: c59f4f681a787c52899a8b3a548cc911867ffad9
- Target: main
- Merged: 2026-12-18 01:59 PKT
- Status: Successfully merged
- Verification: All four backend and frontend checks passed on push and pull request.
- Local tests: 51 passed, 0 failures, 0 errors, 0 skipped.
- Scope: Cinema branches, staff invitations and assignments, screens, seats, scheduling, pricing, public showtimes, policy review and Flyway V4.
- Details: [M03 implementation](M03_CINEMA_MANAGEMENT_IMPLEMENTATION.md)

### M04 — Seat selection and temporary holds

- Branch: feat/M04-seat-selection-and-holds
- Base: M03 merge commit c59f4f6
- Scope: customer seat selection, eight-minute holds, owner-only release, expiry cleanup, migration indexes and integration tests.
- Feature head: a12834f58dfb3accf9a9ffcea0b8d06b893ebf30
- Pull Request: [#7](https://github.com/dev-javedali/BookTix-Application/pull/7)
- Merge commit: 1b0041c27f4a696773019031b1aa869f9a2a1f82
- Merged: 2026-12-18
- Target: main
- Status: Successfully merged
- Verification: Latest GitHub Actions run 50165720351 passed both Backend Build and Tests and Frontend Build and Lint.
- Tests: 54 passed, 0 failures, 0 errors, 0 skipped.
- Scope: customer seat selection, eight-minute holds, owner-only release, expiry cleanup, Flyway V5 indexes and integration tests.
- Details: [M04 implementation](M04_SEAT_SELECTION_AND_HOLDS_IMPLEMENTATION.md)
- QA-discovered correction: direct release after expiry now runs expiry cleanup first; regression test added in PR #8.
- Correction branch: fix/M04-expired-hold-release
- Correction commits: 27dcec8, 1be352c, 59d2dac, 1950484
- Correction PR: [#8](https://github.com/dev-javedali/BookTix-Application/pull/8)
- Correction merge commit: c688ac62bf42e7af50c1fbbc76ad80f52a1d3a79
- Correction CI: run 50170160307 passed Backend Build and Tests and Frontend Build and Lint.
- Post-merge main CI: run 50170568035 passed Backend Build and Tests and Frontend Build and Lint on commit a9295bda6967ce8dcaea55250673679cb53688d9.
- Independent QA retest: pending isolated QA environment and evidence.

### M05 - Booking and Simulated Payment Checkout

- Branch: feat/M05-booking-and-simulated-payment
- Feature head: d6d58bfa4098c0bce5272fa8a198cacb3f20b0f4
- Pull Request: [#16](https://github.com/dev-javedali/BookTix-Application/pull/16)
- Merge commit: 81fd8525c9a8223e2c3ebe86122aa93a2675eb45
- Merged: 2026-12-17
- Status: Successfully merged into main.
- Verification recorded in PR: 74 backend tests, frontend lint/build, concurrent payment protection, payment failure/retry, hold expiry/showtime cutoff, and GitHub Actions CI passed.
- Scope: transactional checkout, simulated payment, idempotency, server-side pricing/availability validation, cancellation policy snapshots, interrupted payment recovery and Flyway V6.

### M06-M07 - Booking History, Tickets and Admission

- Branch: feat/M06-M07-booking-history-tickets-admission
- Feature head: d8b0cd2102dd183e6fe86f01938679172e028045
- Pull Request: [#17](https://github.com/dev-javedali/BookTix-Application/pull/17)
- Merge commit: 24ab224584cb491ab6610fe56bdc977ed6d73dbe
- Merged: 2026-12-18
- Status: Successfully merged into main.
- Verification recorded in PR: 81 backend tests, frontend build/lint and GitHub Actions CI passed.
- Scope: customer booking history, per-seat QR and PDF tickets, admission verification, duplicate scan prevention and audit logging.

### M08-M11 - Booking Changes, City Transfer, Support and Reviews

- Branch: feat/M08-M11-booking-changes-support-reviews
- Feature head: 7df263e2537f56a9c1ce956bc57250817488fa34
- Pull Request: [#18](https://github.com/dev-javedali/BookTix-Application/pull/18)
- Merge commit: 3b71f6d1594642c380f3fdf05dffcc879372b3b7
- Merged: 2026-12-18
- Status: Successfully merged into main.
- Verification recorded in PR: 99 backend tests, frontend build/lint and GitHub Actions CI passed.
- Scope: booking cancellation and simulated refunds, city transfer requests/approvals/settlement, support tickets, in-app notifications, movie ratings/reviews/reporting/moderation and Flyway V7.

### M12-M13 - Operations, Analytics, Maintenance and Recovery

- Branch: feat/M12-M13-analytics-maintenance-recovery
- Base: main at 3b71f6d1594642c380f3fdf05dffcc879372b3b7
- Scope: M12 operations/analytics/audit/maintenance controls and M13 daily/pre-migration backups, integrity checks, isolated recovery and retention.
- Requirements: FR-07.05–06, FR-08.04–06 and FR-09.01–05.
- Pull Request: [#19](https://github.com/dev-javedali/BookTix-Application/pull/19)
- Feature head: e0e965f79301312fbf2a46422c8e6233c1696e09
- Merge commit: 67bd956d9760e98e9f0526ef609ad3c7b6f74b7e
- Status: Successfully merged into main on 2026-12-18.
- Scope: operations analytics, audit history, maintenance controls, encrypted backups, integrity verification, isolated restore testing and retention.

## Branch Management Policy

1. The main branch is the permanent stable project branch.
2. Each major development task must use a separate branch.
3. Complete implementation and verification before creating a PR.
4. Merge only after successful checks and review.
5. Record every completed branch and its merge details here.
6. Delete completed feature branches only after their history is recorded.
7. Preserve commits and pull request records.


### M05 — Seat Hold replacement and deadline enforcement

- Branch: `feature/seat-holds`
- Pull Request: [#20](https://github.com/dev-javedali/BookTix-Application/pull/20)
- Feature commit recorded in branch register: `6c76d03`
- Merge commit: `1c060581d2152633526dc63a9d24816473aeec7e`
- Target: `main`
- Merged: 2026-12-18
- Status: Successfully merged into `main`.
- Scope: 600-second hold deadline, expiry capped at show start, atomic seat replacement without resetting the deadline, inactive-seat protection, customer ownership and countdown UI.
- Integration: PR #20 merged after resolving conflicts in `CinemaIntegrationTests.java`, this branch history, and `Cinema.tsx`.
- Verification: GitHub Actions workflow run [#177](https://github.com/dev-javedali/BookTix-Application/actions/runs/50198611307) completed successfully on the merge commit (`1c060581d2152633526dc63a9d24816473aeec7e`).
- Independent QA retest: tracked separately in the Quality Assurance repository; this application branch-history record does not claim QA sign-off.
