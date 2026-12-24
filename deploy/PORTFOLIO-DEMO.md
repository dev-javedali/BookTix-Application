# Portfolio demo accounts (Neon / Railway)

Use this opt-in feature only with synthetic portfolio data on a dedicated demo
deployment. Never use password-only privileged accounts with real customer or
payment data. Keep actual admin credentials private; a recruiter-facing public demo
should use a separate restricted environment, not publicly shared super-admin credentials.

## Five identities

| Email | Role | Branch |
| --- | --- | --- |
| superadmin@booktix.demo | SUPER_ADMIN (Javed Ali) | All branches |
| karachi.admin@booktix.demo | BRANCH_ADMIN (Aijaz Ali) | Karachi |
| lahore.admin@booktix.demo | BRANCH_ADMIN (Ali Nawaz) | Lahore |
| islamabad.admin@booktix.demo | BRANCH_ADMIN (Tariq Ali) | Islamabad |
| customer@booktix.demo | CUSTOMER (Demo Customer) | Customer portal |

## Enable after merging and deploying to the dedicated demo service

Set these environment variables in the Railway backend's secret manager. Do not
commit passwords, TOTP secrets or connection strings. Use five independently
generated passwords (12–72 UTF-8 bytes, no pipe or semicolon in admin passwords).
The actual passwords are not in the repository.

```text
BOOKTIX_PORTFOLIO_DEMO_ENABLED=true
BOOKTIX_PORTFOLIO_DEMO_REQUIRE_2FA=false
BOOKTIX_PORTFOLIO_DEMO_SEED=true
BOOKTIX_PORTFOLIO_DEMO_CUSTOMER_PASSWORD=<unique customer password>
BOOKTIX_DEMO_ADMIN_ACCOUNTS=superadmin@booktix.demo|<super password>|SUPER_ADMIN|-|;karachi.admin@booktix.demo|<Karachi password>|BRANCH_ADMIN|Karachi|;lahore.admin@booktix.demo|<Lahore password>|BRANCH_ADMIN|Lahore|;islamabad.admin@booktix.demo|<Islamabad password>|BRANCH_ADMIN|Islamabad|
```

The trailing pipe on each record is required; an empty authenticator secret is
permitted only when demo 2FA is explicitly optional. Do not enable the old dev
bootstrap or invitation seeder at the same time. Keep the normal session cookie,
CSRF and database configuration. On startup, Flyway adds the demo customer marker
and the transactional seeder creates or updates the five marked demo accounts;
passwords are stored with the application's Argon2id encoder. Existing non-demo
accounts/branches with conflicting identifiers are never overwritten. The supplied
branch and 14-day showtime seed scripts also initialize sample booking data. A
restart with the seeder enabled refreshes future demo slots without duplication or
reopening cancelled shows. Leave the seed flag enabled only if you want this
ongoing refresh; otherwise disable it after one successful run.

Staff: `/staff/access`. Customer: `/login`. Password verification, login throttling,
CSRF, session expiry and role/branch checks remain enforced. With the demo flag and
optional-authenticator flag enabled, only the four marked staff identities skip
the authenticator challenge, including after a session expires. Other staff still
require their configured TOTP.

## Restore mandatory 2FA

Keep original TOTP/recovery functionality. Provision the four authenticators using
fresh, distinct Base32 secrets in the fifth field of each account record and a stable
`BOOKTIX_TOTP_ENCRYPTION_KEY` (base64 32-byte AES key) and
`BOOKTIX_RECOVERY_CODE_PEPPER` (independent 32+ byte secret).
Set `BOOKTIX_PORTFOLIO_DEMO_REQUIRE_2FA=true` and seed on startup to provision
missing authenticators; existing authenticators are intentionally not overwritten.
Existing authenticator secrets must be managed through authorized enrollment.
Set `BOOKTIX_PORTFOLIO_DEMO_ENABLED=false` and
`BOOKTIX_PORTFOLIO_DEMO_SEED=false` to turn off the portfolio mode and force
ordinary staff authentication. If a demo account has no authenticator it cannot
sign in as staff until one is provisioned. Do not assume changing flags revokes
already authenticated sessions; revoke active staff sessions or allow them to expire
when tightening authentication policy.

## Verification

The CI workflow creates an isolated PostgreSQL test database and runs the backend
and frontend tests. Check the new PortfolioDemoAccountsIntegrationTests and existing
DemoAdminBootstrapIntegrationTests results before merging. After the demo deployment
is enabled, confirm the five rows are active and test each staff/customer login,
logout and a new login. Verify branch admins cannot access other branches and the
customer cannot access admin endpoints. Never run integration tests against the
live database.
