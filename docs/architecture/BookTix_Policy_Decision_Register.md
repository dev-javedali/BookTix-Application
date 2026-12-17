# BookTix Policy Decision Register

## 1. Purpose

This register records approved business policies and outstanding
decisions for BookTix.

The approved SRS v1.3 and SDD v1.0 remain the authoritative
requirements and design baselines.

## 2. Business Policy Decisions

| ID | Area | Approved Position | Outstanding Decision |
|---|---|---|---|
| D1 | Cancellation and Refund | Eligible cancellation results in CANCELLED status and a simulated refund recorded once against the original payment; skip the refund when entitlement is zero. SRS FR-05.02 says to apply the active policy on confirmation and record its reference. Branch Admin defines cancellation deadlines and Super Admin approves or rejects the policy. | Refund calculation details and rounding; whether pending/failed prior refund records reduce entitlement; resolve SRS FR-05.02's active-policy wording against SDD D1's question about retaining the sale-time policy version. The SRS requires the refund not to exceed the original payment less prior refunds, but does not state which refund statuses count. |
| D2 | City Transfer | One successful transfer per booking. After the normal deadline, a special request requires admin review. The original booking remains valid while the request is pending. Approval expires after 10 minutes or either show starts, whichever comes first. | Pending request expiry, film/date/format matching and partial changes. |
| D3 | Reviews | Optional support feedback uses a 1–5 scale. | Movie review eligibility, rating rules and moderation authority. |
| D4 | Maintenance | Block new seat holds, transfer requests and ordinary admin edits. Confirmed tickets and online scans remain available when service permits. Verification fails closed when unavailable. | Treatment of active holds, in-flight payments and cancellation deadlines. |

## 3. Additional Approved Security Decisions

| Area | Approved Position |
|---|---|
| Administrator Authentication | Super Admin and Branch Admin require password plus authenticator-app OTP. Recovery codes support lost authenticator access. |
| Customer Authentication | Standard email and password authentication. |
| Account Security | Customers can review recent login activity, log out other sessions and receive suspicious-login notifications. |
| Account Deletion | Password re-verification is required. Requests are blocked while active upcoming bookings exist. Retained transaction records follow applicable retention requirements; eligible personal data is deleted or anonymized. |

## 4. Backup and Recovery Decisions

- Automated daily database backups.
- Backup before database migrations.
- Secure backup storage.
- Backup health and last-backup visibility for Super Admin.
- Periodic restore testing.
- Monthly isolated recovery drill.
- Backup retention: 30 days.
- Audit history retention: one year.
- Booking and transaction retention: three years, subject to applicable obligations.
- Recovery Time Objective (RTO): four hours.
- Recovery Point Objective (RPO): at most 24 hours.

## 5. Decision Control

- Do not invent or assume owner approval.
- Record the decision, owner and approval date.
- Update affected requirements and test cases after approval.
- Preserve the approved SRS baseline until a formal revision is approved.
- Keep unresolved policy details explicitly marked as outstanding.

## 6. References

- BookTix SRS v1.3, Sections 8.2 and 8.3.
- BookTix SDD v1.0, Section 10.1.
- ADR-001: BookTix Technology Stack and Architecture.

## 7. Status

The approved positions are recorded above.
Outstanding policy details require project-owner decisions
before dependent behaviour is finalized.

## 8. B06 Refund and Database Evidence

This section records implementation evidence; it does not approve additional policy.

- SRS v1.3 FR-05.01 checks owner, status, and approved branch deadline. FR-05.02 applies the active policy on customer confirmation and records its reference. FR-05.03 records each eligible simulated cancellation refund once against the original payment and skips a zero entitlement.
- The SRS §4 data dictionary states that a refund cannot exceed the original payment less prior refunds. It does not specify whether pending or failed refund rows count. SRS §8.3 and SDD D1 leave deductions, rounding, and policy-version treatment open.
- The SRS identifies the original payment for the cancellation but does not define its required payment status or which payment to choose if there are multiple records. Do not silently add a `SUCCESS` predicate.
- The current schema has a refund-to-payment foreign key, positive amount/status checks, unique refund operation ID, and a non-unique `(payment_id, created_at)` index. It has no cumulative-payment cap, refund trigger, or V2 migration.
- The current constraints do not prevent concurrent requests with distinct operation IDs from exceeding a payment's amount. An exclusive application service can enforce the approved rule transactionally by serializing on the common payment record and writing the refund atomically; direct database writers would require an approved database-side guard. Neither approach may invent the unresolved status, deduction, rounding, or policy-version rules.
- Approved SRS v1.3 and SDD v1.0 remain unchanged. No V2 or refund trigger is approved or implemented.
