# BookTix Database Entity Relationship Diagram

**Version:** 1.0

**Milestone:** B06 - Database Foundation

**Baseline:** Approved SRS v1.3 / SDD v1.0

**Database:** PostgreSQL 17
**Status:** Verified against the existing database and a fresh Flyway V1 migration.

The diagrams below show the relational model at a domain level. Composite foreign keys and all 66 physical FK definitions are enumerated in the [database schema reference](../BookTix_Database_Schema_v1.0.md). `o{` indicates an optional one-to-many relationship; where a relationship uses a nullable FK, the child-side relationship is optional. The diagrams do not imply that the database enforces minimum child counts or application transaction behavior.

## 1. Identity and access

```mermaid
erDiagram
    ACCOUNT ||--o| CUSTOMER : profile
    ACCOUNT ||--o| ADMIN : profile
    ACCOUNT ||--o{ SESSION : has
    ADMIN ||--o| ADMIN_AUTHENTICATOR : uses
    ADMIN ||--o{ ADMIN_RECOVERY_CODE : owns
    ADMIN ||--o{ ADMIN_ASSIGNMENT : receives
    CINEMA_BRANCH ||--o{ ADMIN_ASSIGNMENT : scopes
    ACCOUNT o|--o{ AUDIT_EVENT : acts
    ACCOUNT ||--o{ COMMAND : initiates
```

## 2. Cinema, catalogue and seat inventory

```mermaid
erDiagram
    CITY ||--o{ CINEMA_BRANCH : contains
    CINEMA_BRANCH ||--o{ SCREEN : operates
    SCREEN ||--o{ SEAT : contains
    MOVIE ||--o{ SCREENING : schedules
    SCREEN ||--o{ SCREENING : hosts
    SCREENING ||--o{ SCREENING_SEAT : offers
    SEAT ||--o{ SCREENING_SEAT : allocated
```

## 3. Holds, bookings, payments and admission

```mermaid
erDiagram
    CUSTOMER ||--o{ SEAT_HOLD : owns
    SCREENING ||--o{ SEAT_HOLD : for
    SEAT_HOLD ||--o{ HOLD_LINE : contains
    SCREENING_SEAT ||--o{ HOLD_LINE : reserves
    CUSTOMER ||--o{ BOOKING : makes
    SCREENING ||--o{ BOOKING : receives
    BOOKING ||--o{ BOOKING_SEAT : contains
    SCREENING_SEAT ||--o{ BOOKING_SEAT : allocates
    BOOKING ||--o{ PAYMENT : receives
    PAYMENT ||--o{ REFUND : has
    BOOKING_SEAT ||--o| TICKET : issues
    TICKET ||--o{ ADMISSION_SCAN : scanned
    BOOKING_SEAT ||--o{ ADMISSION_SCAN : identifies
    BOOKING o|--o{ LEDGER_ENTRY : records
    CITY_TRANSFER o|--o{ LEDGER_ENTRY : records
```

## 4. Transfers, policies and support

```mermaid
erDiagram
    BOOKING ||--o{ CITY_TRANSFER : root_source_or_destination
    CUSTOMER ||--o{ CITY_TRANSFER : requests
    ADMIN o|--o{ CITY_TRANSFER : reviews
    CITY_TRANSFER ||--o{ TRANSFER_ROUTE : routes
    CINEMA_BRANCH ||--o{ TRANSFER_ROUTE : original_or_destination
    SCREENING ||--o{ TRANSFER_ROUTE : original_or_destination
    CITY_TRANSFER ||--o| TRANSFER_AMOUNT : records
    CITY_TRANSFER ||--o| TRANSFER_RESULT : completes
    CITY_TRANSFER ||--o{ TRANSFER_REVIEW : reviewed
    ADMIN o|--o{ TRANSFER_REVIEW : decides
    BOOKING ||--o{ TRANSFER_RESULT : destination
    POLICY o|--o{ BOOKING : referenced_by
    POLICY o|--o{ TRANSFER_RESULT : referenced_by
    CINEMA_BRANCH o|--o{ POLICY : configures
    ADMIN o|--o{ POLICY : approves
    CUSTOMER ||--o{ SUPPORT_TICKET : submits
    CINEMA_BRANCH o|--o{ SUPPORT_TICKET : routes
    BOOKING o|--o{ SUPPORT_TICKET : concerns
    SUPPORT_TICKET ||--o{ SUPPORT_REPLY : contains
    ACCOUNT ||--o{ SUPPORT_REPLY : authors
```

## 5. Reviews, notifications and operations

```mermaid
erDiagram
    CUSTOMER ||--o{ MOVIE_REVIEW : writes
    MOVIE ||--o{ MOVIE_REVIEW : receives
    MOVIE_REVIEW ||--o{ REVIEW_REPORT : reported
    ACCOUNT ||--o{ REVIEW_REPORT : reports
    AUDIT_EVENT o|--o{ REVIEW_REPORT : referenced_by
    CUSTOMER ||--o{ NOTIFICATION : receives
    COMMAND ||--o{ OUTBOX : produces
    BACKUP ||--o{ RESTORE_TEST : verifies
```

## 6. Database-enforced relationship rules

* `account.email_key` is unique. The schema does not define the application normalization algorithm for this value.
* A physical seat is scoped to a screen. Composite foreign keys keep screening inventory, holds, and booking-seat rows aligned to that screen and screening.
* `ticket.booking_seat_id` is unique, so at most one ticket row can reference a booking seat. Ticket QR digests are also unique.
* A partial unique index allows at most one accepted admission scan per ticket.
* A partial unique index allows at most one completed city transfer per root booking.
* A GiST exclusion constraint prevents overlapping scheduled/active screenings in the same screen, using half-open time ranges.
* Payment and refund operation IDs are unique. Refund amounts must be positive, but the schema does not enforce a cumulative refund cap or select an eligible original payment.

Application authorization, quote freshness, atomic workflows, concurrency control, data retention and policy interpretation remain application/service responsibilities unless separately enforced by an approved database rule. In particular, the current schema has no refund trigger; see the refund requirements and enforcement analysis in the [database schema reference](../BookTix_Database_Schema_v1.0.md).

## 7. Status

This is the verified logical ERD for B06. It describes the implemented schema; it does not extend business rules. The approved SRS v1.3 and SDD v1.0 remain unchanged and authoritative.
