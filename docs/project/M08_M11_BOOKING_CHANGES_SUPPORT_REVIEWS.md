# M08–M11 • Booking changes, support and reviews

These changes build on the merged M06–M07 release. Flyway V7 extends the existing
schema, adds booking terms and computes refundable balances across linked orders.
Back up the database before applying migrations. All money is simulated in PKR.

## Customer workflows

Open **Account → Bookings & support** for notices, support threads, transaction
history and available booking actions. Ticket copies remain in Booking history.

- Cancellation uses the currently approved branch policy. Review the cutoff and
  full booking refund, then confirm. The server rechecks the policy version and
  time and retains the original checkout policy and cancellation policy separately.
  Used tickets block cancellation. Zero totals create no refund transaction.
- Once cancellation closes, request a different city for the same film before the
  transfer cutoff. Staff at the original branch review the reason. Rejections
  require a reason. Approval expires after ten minutes or at either show start,
  whichever comes first. The countdown is advisory. Server time controls acceptance.
- Select 1–12 seats after approval. These choices remain local until confirmation.
  The server acquires and converts destination seats inside one transaction.
  Declines, conflicts and expiry leave no pending destination holds. Only the
  price difference is charged or refunded. Successful settlement supersedes old
  tickets. Replaying the same selection returns the same replacement.
- Each conversation belongs to a branch. An optional booking reference must match
  the sender and branch. Staff can ask for details, respond and resolve a thread.
  Inbox alerts include booking changes, replies and sign-ins from a previously
  unseen browser user-agent after the first recorded session.
- Rate a used or completed booking once, from one to five stars. Comments are
  optional. Open a film in Movies to read public reviews or report a review.

## Staff workflows

Branch Admins open Cinema management, select the assigned branch and open
Transfers & support. The upcoming screening editor also offers cancellation
with a required reason. A screening with used tickets or an inconsistent
payment balance requires resolution before bulk cancellation.

Super Admins can read support threads and review reports, hide or restore a
review, or dismiss a report by keeping the review visible. Decisions retain
the actor, timestamp and reason. Hidden reviews are excluded from public ratings.

## Configuration and operations

The existing ticket key must remain stable. To enable administrator email,
configure BOOKTIX_MAIL_ENDPOINT (HTTPS), BOOKTIX_MAIL_KEY and BOOKTIX_MAIL_FROM.
The provider must accept a bearer-authenticated JSON POST with from, to (array),
subject and text. An after-commit listener records INVITATION_EMAIL separately
as NOT_CONFIGURED, ACCEPTED or FAILED. Provider acceptance does not guarantee
delivery. The existing 24-hour private invitation code remains available.
No external email service is required for customer notices.

## Developer verification

Use a disposable PostgreSQL database with the test profile. Run the backend
integration suite, frontend production build and source lint. Tests include
policy changes, cancellation replay, free tickets, show cancellation, transfer
approval, rejection, expiry, stale inventory, simultaneous confirmations,
price adjustments, support ownership, review moderation and session alerts.
