# BookTix Policy Decision Register

## 1. Purpose

This register records approved business policies and outstanding
decisions for BookTix.

The approved SRS v1.3 and SDD v1.0 remain the authoritative
requirements and design baselines.

## 2. Business Policy Decisions

| ID | Area | Approved Position | Outstanding Decision |
|---|---|---|---|
| D1 | Cancellation and Refund | Eligible cancellation results in CANCELLED status and simulated refund. Existing bookings retain their saved cancellation policy. Branch Admin defines cancellation deadlines and Super Admin approves or rejects the policy. | Refund deductions and rounding rules. |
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
