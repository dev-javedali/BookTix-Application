# BookTix Project Branch History

This document maintains the development branch history of BookTix.
It records branch purpose, commits, pull requests and integration status.

## Branch Register

| Branch | Purpose | Key Commit | Pull Request | Merge Commit | Status |
|---|---|---|---|---|---|
| main | Permanent stable project branch | - | - | c59f4f6 | Active |
| chore/project-setup | B05 - Project Setup and CI | 7720282 | #1 | 5ef1950 | Merged |
| docs/architecture-decisions | Architecture documentation and policy decisions | 6178fa4 | #2 | c028870 | Merged |
| feat/database-foundation | B06 - PostgreSQL Database Foundation | b722dbc | #3 | 4c88335 | Merged |
| feat/M01-identity-and-access | M01 - Identity and Access | bc85538 | #4 | 4c7a014 | Merged |
| feat/M02-movie-catalogue | M02 - Movie Catalogue Foundation | e938f4e | #5 | c40a61f | Merged |
| feat/M03-cinema-management | M03 - Cinema Management and Scheduling | dbdfed1 | #6 | c59f4f6 | Merged |\n| feature/seat-holds | M05 - 600-second atomic seat holds, replacement and show-start expiry | `ef7515a` | Not created — owner creates PR | — | In progress; CI pending |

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

## Branch Management Policy

1. The main branch is the permanent stable project branch.
2. Each major development task must use a separate branch.
3. Complete implementation and verification before creating a PR.
4. Merge only after successful checks and review.
5. Record every completed branch and its merge details here.
6. Delete completed feature branches only after their history is recorded.
7. Preserve commits and pull request records.


### M05 — Seat Holds (in progress)

- Branch: `feature/seat-holds`
- Base: `main` at `3be08c52bb3ba5a8c83967a50e676a34df4c8045`
- QA issue: [#9](https://github.com/dev-javedali/BookTix-Quality-Assurance/issues/9)
- DEV issue: [#15](https://github.com/dev-javedali/BookTix-Application/issues/15)
- Scope: FR-03.01–FR-03.03; 600-second deadline, atomic replacement, earlier show-start expiry, concurrency and customer UI countdown.
- PR: not created; project owner creates PR after CI and review readiness.

### M05 — Seat Holds verification update (2026-12-18)

- Branch: `feature/seat-holds`
- Verified head: `ae6f69996b4179aaa4db7a8ec8154b15fa3f4a81`
- Latest DEV CI: [Run #173](https://github.com/dev-javedali/BookTix-Application/actions/runs/50197478513) — **passed**.
- Backend: 76 tests passed, 0 failures, 0 errors, 0 skipped.
- Frontend: lint and production build passed.
- Correction: blocked seats remain visible as `BLOCKED`; inactive seats are rejected by hold creation. Regression assertions and implementation notes now match this behavior.
- PR: not created; project owner retains PR creation.
- Integration note: this branch is 23 commits ahead and 54 commits behind current `main`; synchronize/rebase against the current mainline before proposing a merge. Passing branch CI does not certify merge readiness against current main.
- QA: independent QA retest remains pending until the exact DEV revision is integrated and handed over.
