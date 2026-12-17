# M01 Identity and Access Implementation

## Status and scope

This implementation provides customer identity, server-managed browser sessions, administrator two-factor authentication, and a first branch-scoped authorization endpoint. It reuses the account, customer, admin, admin assignment, authenticator, recovery-code, and session tables from Flyway V1. V2 adds session expiry metadata without dropping or rewriting existing business data.

The approved SRS v1.3 and SDD v1.0 remain unchanged. The requirement table below uses the original SRS identifiers; a combined requirement is marked partial when only its identity/access portion is implemented.

## API reference

All endpoints are under `/api/v1` and exchange JSON. Successful responses use `{ "success": true, "message": "...", "data": ... }`; errors use `{ "success": false, "message": "...", "errors": [] }`.

| Method and path | Access | Purpose |
|---|---|---|
| `GET /auth/csrf` | Public | Issue a CSRF token for a browser request |
| `POST /auth/register` | Public + CSRF | Create a customer account |
| `POST /auth/login` | Public + CSRF | Verify email/password; administrators receive a limited second-factor challenge |
| `POST /auth/totp/verify` | Challenge + CSRF | Finish administrator sign-in with a TOTP code |
| `POST /auth/recovery/verify` | Challenge + CSRF | Finish administrator sign-in with a single-use recovery code |
| `GET /auth/me` | Authenticated | Return the current account and role |
| `POST /auth/logout` | Authenticated + CSRF | Revoke and invalidate the current session |
| `GET /account/profile` | Customer | View the customer profile |
| `PUT /account/profile` | Customer + CSRF | Update full name and phone |
| `POST /account/password` | Customer + CSRF | Verify current password, change password, and revoke other sessions |
| `GET /account/sessions` | Customer | List active sessions and metadata |
| `POST /account/sessions/revoke-others` | Customer + CSRF | Revoke all active customer sessions except the current one |
| `GET /admin/branches/{branchId}` | Branch Admin or Super Admin | Read a branch; Branch Admin assignment is rechecked on every request |
| `GET /admin/branches` | Super Admin | List branches |
| `POST /admin/recovery-codes` | Fully authenticated administrator + CSRF | Rotate and display ten recovery codes once |

Registration requires a valid email and a password of at least 12 characters. Passwords are stored with Spring Security's delegating password encoder (BCrypt); plaintext passwords are never persisted. Email is trimmed and normalized to lowercase before enforcing the existing unique `email_key`.

## Authentication and authorization

- Customers authenticate with email and password.
- Branch Admin and Super Admin authentication requires password plus a 6-digit authenticator-app TOTP. A password-only administrator login remains an incomplete challenge and cannot access protected routes.
- TOTP secrets are encrypted with AES-256-GCM in the existing `admin_authenticator.encrypted_secret` field.
- Recovery codes are random, displayed once, and stored as HMAC-SHA-256 digests with a deployment-only pepper. Consumed or replaced codes cannot be used again.
- Successful login rotates the servlet session identifier. The browser receives a server-managed `JSESSIONID` cookie configured HttpOnly and SameSite=Lax. Set `SESSION_COOKIE_SECURE=true` when serving over HTTPS.
- CSRF protection applies to state-changing requests. The frontend fetches a session-bound CSRF token and sends it in `X-CSRF-TOKEN`; it does not persist credentials or session tokens in browser storage.
- Session metadata is stored in the existing `session` table. Revocation, expiry, account status, admin status, and current role are checked on protected requests. Active Branch Admin assignments are checked for each branch read.
- Customers are denied `/admin/**`; Branch Admins cannot read branches outside active assignments; Super Admin branch listing is role-restricted.

## Environment configuration

Existing PostgreSQL variables remain required: `POSTGRES_HOST`, `POSTGRES_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PASSWORD`. `PORT` defaults to 8080.

Set these through the process environment or your IDE run configuration; do not commit generated values:

- `SESSION_COOKIE_SECURE`: `false` for local HTTP only; `true` behind HTTPS in deployment.
- `BOOKTIX_TOTP_ENCRYPTION_KEY`: Base64 encoding of exactly 32 random bytes.
- `BOOKTIX_RECOVERY_CODE_PEPPER`: at least 32 bytes of independently generated secret material.
- `BOOKTIX_DEMO_ADMIN_SETUP`: opt-in flag; effective only with the `dev` Spring profile.
- `BOOKTIX_DEMO_ADMIN_EMAIL`, `BOOKTIX_DEMO_ADMIN_PASSWORD`, `BOOKTIX_DEMO_ADMIN_TOTP_SECRET`: development-only account settings.
- `BOOKTIX_DEMO_ADMIN_ROLE`: `BRANCH_ADMIN` or `SUPER_ADMIN`.
- `BOOKTIX_DEMO_ADMIN_BRANCH_ID`: required for a Branch Admin; omit for a Super Admin.

### Development-only administrator bootstrap

1. Start the local PostgreSQL database and identify an active `cinema_branch` ID for a Branch Admin.
2. Generate independent encryption and recovery-code secrets. In PowerShell, each execution of this snippet prints a different Base64 value:

   ```powershell
   $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
   $bytes = New-Object byte[] 32
   $rng.GetBytes($bytes)
   [Convert]::ToBase64String($bytes)
   ```

   Use one value for `BOOKTIX_TOTP_ENCRYPTION_KEY` and a separately generated value for `BOOKTIX_RECOVERY_CODE_PEPPER`.
3. Generate a private Base32 TOTP secret, enter that same secret into an authenticator app, and configure it as `BOOKTIX_DEMO_ADMIN_TOTP_SECRET`. Keep the secret and demo password out of source control and logs.
4. Set `SPRING_PROFILES_ACTIVE=dev`, set the bootstrap variables above, and set `BOOKTIX_DEMO_ADMIN_SETUP=true`. Start the backend with `.\mvnw.cmd spring-boot:run` from `backend`.
5. After administrator login, use **Generate new recovery codes** and store the returned codes securely. The bootstrap does not print passwords, TOTP secrets, or recovery codes.

The bootstrap creates a new administrator only when configured and does not reset an existing account's password or replace an existing authenticator. Do not enable this profile or flag in production.

## Database migration

`V2__add_session_expiry.sql` adds `session.expires_at`, backfills existing session rows to 30 minutes after last activity (or login time), makes the field required, and adds a partial active-session expiry index. V1 is unchanged. Hibernate remains in `validate` mode; Flyway owns schema changes.

## Verification

Run backend checks from `backend`:

```powershell
.\mvnw.cmd -B clean verify
```

The test profile expects an isolated PostgreSQL database named `booktix_b06_test` and uses test-only cryptographic fixtures. Identity integration tests cover normalized registration, duplicate/invalid registration, password hashing, generic login failures, current-password verification, profile updates, logout, session enumeration/revocation, CSRF enforcement, admin second-factor challenge, one-time recovery codes, and role/branch access. TOTP unit tests include an RFC 6238 vector and secret encryption round-trip.

Run frontend checks from `frontend`:

```powershell
npm run lint
npm run build
```

Vite proxies `/api` to `http://localhost:8080` by default. Override the development proxy target with `BOOKTIX_API_URL`.

## Requirement traceability

| Approved SRS v1.3 ID | Implementation | Tests | Status |
|---|---|---|---|
| FR-01.01 | `AccountService`, `IdentityController` registration | `IdentityIntegrationTests` registration and duplicate cases | Implemented |
| FR-01.02 | `AuthService`, `SessionService`, `IdentityController` login/logout | Customer login/logout integration test | Implemented |
| FR-01.03 | `AccountController`, `AccountService` profile and password routes | Profile update and current-password integration cases | Implemented |
| FR-01.04 | `SessionService` records login time, user-agent browser/device, and `Unknown` location | Session listing integration case | Partial: no geolocation provider |
| FR-01.05 | `SessionService.revokeOthers` and active-session filter | Session revocation integration case | Partial: suspicious-login detection and in-app alert are deferred |
| FR-01.06 | No deletion endpoint | — | Deferred: booking-aware deletion and retention belong to later milestones |
| FR-07.01 | `AuthService`, `AdminSecondFactorService`, `AdminAuthorizationService` | Administrator challenge and branch-boundary integration cases | Partial: authentication and assignment foundation only; operational branch features are deferred |
| FR-07.02–FR-07.06 | No movie, screen, showtime, booking, support, or policy operations | — | Deferred to later business milestones |
| FR-08.01 | Admin password + TOTP/recovery login in `AuthService` | Recovery-login and TOTP RFC tests | Implemented for the authentication foundation; initial secret provisioning is development-only |
| FR-08.02–FR-08.05 | No city/branch administration, policy workflow, analytics, audit, or maintenance UI | — | Deferred |
| FR-08.06 | `SecurityConfig`, `ActiveSessionFilter`, `AdminAuthorizationService` | Customer denial, Super Admin access, branch assignment/revocation tests | Partial foundation: other domain-resource permissions are deferred with those modules |
| SEC-01 | Customer password and mandatory admin second factor | Login and admin challenge integration tests | Implemented |
| SEC-02 | HMAC-digested, transactionally consumed recovery codes | Recovery login and reuse rejection integration cases | Implemented |
| SEC-03 | Backend role and branch checks on implemented admin routes | Role/branch integration cases | Partial: owner/booking checks await booking endpoints |
| SEC-04 | Session invalidation and no credential values in API session metadata | Logout and session-revocation integration cases | Partial: no central audit-reporting module exists yet |

## Known limitations

- Servlet sessions are held by the running application instance. An application restart invalidates them; shared/distributed session storage is not included.
- Approximate location is `Unknown`; there is no geolocation or suspicious-login notification integration.
- Administrator TOTP enrollment is provisioned through the opt-in development bootstrap; there is no public enrollment or QR-code workflow.
- Administrator invitation, assignment management UI, customer account deletion, booking ownership checks, audit reports, and other operational branch/Super Admin modules are outside this identity foundation.
