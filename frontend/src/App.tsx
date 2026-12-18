import { CustomerDesk, MonitoringDesk } from './Aftercare'
import { BookingHistory } from './Tickets'
import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import {
  ApiError,
  apiRequest,
} from './api'
import type { AccountProfile, ActiveSession, BranchInfo, LoginResult } from './api'
import MovieCatalogue from './MovieCatalogue'
import './App.css'
import { CinemaDesk, Invitation, Showtimes } from './Cinema'
import { OperationsDesk, ServiceNotice } from './Operations'

type AuthMode = 'customer' | 'admin'
const sections = ['catalogue', 'showtimes', 'about', 'contact', 'account'] as const
const currentPage = (hash: string) => sections.find(page => page === hash.slice(1).split('?')[0]) ?? 'catalogue'

function App() {
  const [historyVersion, setHistoryVersion] = useState(0)
  const [account, setAccount] = useState<AccountProfile | null>(null)
  const [route, setRoute] = useState(location.hash)
  const activeSection = currentPage(route)
  const movieTitle = new URLSearchParams(route.split('?')[1]).get('title') ?? ''
  useEffect(() => {
    function navigate() {
      setRoute(location.hash)
      window.scrollTo(0, 0)
    }
    window.addEventListener('hashchange', navigate)
    return () => window.removeEventListener('hashchange', navigate)
  }, [])
  const [loadingSession, setLoadingSession] = useState(true)
  const [busy, setBusy] = useState(false)
  const [authMode, setAuthMode] = useState<AuthMode>('customer')
  const [registering, setRegistering] = useState(false)
  const [twoFactorPending, setTwoFactorPending] = useState(false)
  const [usingRecoveryCode, setUsingRecoveryCode] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [sessions, setSessions] = useState<ActiveSession[]>([])
  const [recoveryCodes, setRecoveryCodes] = useState<string[]>([])
  const [branches, setBranches] = useState<BranchInfo[]>([])
  const [branchId, setBranchId] = useState('')

  useEffect(() => {
    apiRequest<AccountProfile>('/api/v1/auth/me')
      .then(setAccount)
      .catch((requestError: unknown) => {
        if (!(requestError instanceof ApiError) || requestError.status !== 401) {
          setError(messageFor(requestError))
        }
      })
      .finally(() => setLoadingSession(false))
  }, [])

  async function submitRegistration(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setNotice('')
    setBusy(true)
    const form = new FormData(event.currentTarget)
    try {
      await apiRequest<AccountProfile>('/api/v1/auth/register', {
        method: 'POST',
        body: {
          fullName: form.get('fullName'),
          email: form.get('email'),
          password: form.get('password'),
          phone: form.get('phone') || null,
        },
      })
      setRegistering(false)
      setNotice('Your account is ready. Sign in to continue.')
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function submitLogin(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setNotice('')
    setBusy(true)
    const form = new FormData(event.currentTarget)
    try {
      const result = await apiRequest<LoginResult>('/api/v1/auth/login', {
        method: 'POST',
        body: {
          email: form.get('email'),
          password: form.get('password'),
        },
      })
      acceptLoginResult(result)
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function submitSecondFactor(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setBusy(true)
    const form = new FormData(event.currentTarget)
    try {
      const result = await apiRequest<LoginResult>(
        `/api/v1/auth/${usingRecoveryCode ? 'recovery/verify' : 'totp/verify'}`,
        {
          method: 'POST',
          body: { code: form.get('code') },
        },
      )
      acceptLoginResult(result)
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  function acceptLoginResult(result: LoginResult) {
    if (result.twoFactorRequired) {
      setTwoFactorPending(true)
      setNotice('Enter your authenticator code to finish signing in.')
      return
    }
    if (result.authenticated && result.account) {
      setAccount(result.account)
      setTwoFactorPending(false)
      setNotice('')
      setError('')
    }
  }

  async function logout() {
    setError('')
    setBusy(true)
    try {
      await apiRequest<null>('/api/v1/auth/logout', { method: 'POST' })
      setAccount(null)
      setSessions([])
      setRecoveryCodes([])
      setTwoFactorPending(false)
      setNotice('You have signed out.')
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function loadSessions() {
    setError('')
    setBusy(true)
    try {
      setSessions(await apiRequest<ActiveSession[]>('/api/v1/account/sessions'))
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function revokeOtherSessions() {
    setError('')
    setNotice('')
    setBusy(true)
    try {
      const revoked = await apiRequest<number>('/api/v1/account/sessions/revoke-others', {
        method: 'POST',
      })
      setNotice(`${revoked} other session${revoked === 1 ? '' : 's'} revoked.`)
      await loadSessions()
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function updateProfile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setNotice('')
    setBusy(true)
    const form = new FormData(event.currentTarget)
    try {
      const updated = await apiRequest<AccountProfile>('/api/v1/account/profile', {
        method: 'PUT',
        body: {
          fullName: form.get('fullName'),
          phone: form.get('phone') || null,
        },
      })
      setAccount(updated)
      setNotice('Profile updated.')
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function changePassword(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const formElement = event.currentTarget
    setError('')
    setNotice('')
    setBusy(true)
    const form = new FormData(event.currentTarget)
    try {
      await apiRequest<null>('/api/v1/account/password', {
        method: 'POST',
        body: {
          currentPassword: form.get('currentPassword'),
          newPassword: form.get('newPassword'),
        },
      })
      formElement.reset()
      setNotice('Password changed. Your other sessions have been signed out.')
      await loadSessions()
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function createRecoveryCodes() {
    setError('')
    setNotice('')
    setBusy(true)
    try {
      const result = await apiRequest<{ codes: string[] }>('/api/v1/admin/recovery-codes', {
        method: 'POST',
      })
      setRecoveryCodes(result.codes)
      setNotice('Save these codes now. This is the only time they will be displayed.')
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function showAllBranches() {
    setError('')
    setBusy(true)
    try {
      setBranches(await apiRequest<BranchInfo[]>('/api/v1/admin/branches'))
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function showBranch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setBusy(true)
    try {
      const branch = await apiRequest<BranchInfo>(
        `/api/v1/admin/branches/${encodeURIComponent(branchId)}`,
      )
      setBranches([branch])
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  if (loadingSession) {
    return <main className="shell"><p className="loading">Loading your account…</p></main>
  }

  return (
    <main className="shell">
      <header className="topbar">
        <a className="brand" href="#catalogue" aria-label="BookTix home"><img src="/booktix.webp" alt="BookTix" /></a>
        <nav className="topbar-nav" aria-label="Main navigation">
          {sections.slice(0, 4).map((page, index) => (
            <a key={page} href={'#' + page} aria-current={activeSection === page ? 'page' : undefined}>
              {['Movies', 'Showtimes', 'About', 'Contact us'][index]}
            </a>
          ))}
        </nav>
        <a className="action" href="#account">{account ? 'Account' : 'Sign in'}</a>
        {account && (
          <div className="topbar-account">
            <span className="role-tag">{formatRole(account.role)}</span>
            <button type="button" className="button button-quiet" onClick={logout} disabled={busy}>
              Sign out
            </button>
          </div>
        )}
      </header>

      <ServiceNotice />
      <div className="content">
        {activeSection === 'account' && <div className="intro">
          <p className="eyebrow">YOUR BOOKTIX ACCOUNT</p>
          <h1>{account ? 'Welcome, ' + (account.fullName || account.email) : 'Your tickets in one place'}</h1>
        </div>}

        {activeSection === 'about' && <section className="info">
          <p className="eyebrow">ABOUT BOOKTIX</p>
          <h1>Plan your cinema visit</h1>
          <p>BookTix brings movie listings, branch schedules and digital tickets together. Find a screening by city and date. All showtimes use Pakistan time and prices are in PKR.</p>
          <h2>From seat to screen</h2>
          <p>Sign in, select up to 12 seats and confirm the branch before your hold expires. Checkout uses simulated payments. Your QR tickets and downloadable PDFs appear under Account.</p>
          <a className="action" href="#showtimes">Find a show</a>
        </section>}
        {activeSection === 'contact' && <section className="info">
          <p className="eyebrow">CUSTOMER SUPPORT</p>
          <h1>Contact us</h1>
          <p>For ticket, cancellation or transfer questions, contact the branch handling your booking. Choose the branch and include your booking number if you have one. Replies appear in your support threads.</p>
          {account?.role === 'CUSTOMER'
            ? <CustomerDesk supportOnly updated={() => setHistoryVersion(v => v + 1)} />
            : <><p>Open Bookings &amp; support in your customer account, then select Contact branch support.</p>
              <a className="action" href="#account">{account ? 'Manage account' : 'Sign in for support'}</a></>}
        </section>}

        {(error || notice) && (
          <div className={error ? 'message message-error' : 'message message-success'} role="status" aria-live="polite">
            {error || notice}
          </div>
        )}

        {activeSection === 'showtimes' && <Showtimes key={route} initialTitle={movieTitle} account={account} />}
        {activeSection === 'catalogue' && <MovieCatalogue account={account} />}

        {activeSection === 'account' && !account && (
          <section className="auth-card" aria-labelledby="auth-heading">
            {twoFactorPending ? (
              <>
                <p className="eyebrow">ADMINISTRATOR VERIFICATION</p>
                <h2 id="auth-heading">One more step</h2>
                <p className="muted">Enter a code from your authenticator app.</p>
                <form className="form" onSubmit={submitSecondFactor}>
                  <label htmlFor="secondFactorCode">{usingRecoveryCode ? 'Recovery code' : '6-digit code'}</label>
                  <input
                    id="secondFactorCode"
                    name="code"
                    required
                    minLength={usingRecoveryCode ? 16 : 6}
                    maxLength={usingRecoveryCode ? 32 : 6}
                    inputMode={usingRecoveryCode ? 'text' : 'numeric'}
                    autoComplete="one-time-code"
                    autoFocus
                  />
                  <button type="submit" className="button button-primary" disabled={busy}>
                    {busy ? 'Verifying…' : 'Verify and sign in'}
                  </button>
                </form>
                <button
                  type="button"
                  className="text-button"
                  onClick={() => setUsingRecoveryCode(!usingRecoveryCode)}
                >
                  {usingRecoveryCode ? 'Use authenticator app instead' : 'Use a recovery code'}
                </button>
                <button
                  type="button"
                  className="text-button"
                  onClick={() => {
                    setTwoFactorPending(false)
                    setNotice('')
                  }}
                >
                  Cancel sign-in
                </button>
              </>
            ) : (
              <>
                <div className="auth-tabs" role="tablist" aria-label="Sign-in type">
                  <button
                    type="button"
                    role="tab"
                    aria-selected={authMode === 'customer'}
                    className={authMode === 'customer' ? 'auth-tab active' : 'auth-tab'}
                    onClick={() => { setAuthMode('customer'); setRegistering(false); setError('') }}
                  >
                    Customer
                  </button>
                  <button
                    type="button"
                    role="tab"
                    aria-selected={authMode === 'admin'}
                    className={authMode === 'admin' ? 'auth-tab active' : 'auth-tab'}
                    onClick={() => { setAuthMode('admin'); setRegistering(false); setError('') }}
                  >
                    Administrator
                  </button>
                </div>
                <p className="eyebrow">{registering ? 'JOIN BOOKTIX' : 'WELCOME BACK'}</p>
                <h2 id="auth-heading">
                  {registering ? 'Create your account' : authMode === 'admin' ? 'Admin sign in' : 'Sign in to BookTix'}
                </h2>
                {registering ? (
                  <form className="form" onSubmit={submitRegistration}>
                    <label htmlFor="fullName">Full name</label>
                    <input id="fullName" name="fullName" autoComplete="name" required maxLength={150} />
                    <label htmlFor="registerEmail">Email</label>
                    <input id="registerEmail" name="email" type="email" autoComplete="email" required maxLength={254} />
                    <label htmlFor="phone">Phone <span className="optional">(optional)</span></label>
                    <input id="phone" name="phone" type="tel" autoComplete="tel" maxLength={30} />
                    <label htmlFor="registerPassword">Password</label>
                    <input
                      id="registerPassword"
                      name="password"
                      type="password"
                      autoComplete="new-password"
                      required
                      minLength={12}
                      maxLength={72}
                    />
                    <p className="field-note">Use at least 12 characters.</p>
                    <button type="submit" className="button button-primary" disabled={busy}>
                      {busy ? 'Creating account…' : 'Create account'}
                    </button>
                  </form>
                ) : (
                  <form className="form" onSubmit={submitLogin}>
                    <label htmlFor="loginEmail">Email</label>
                    <input id="loginEmail" name="email" type="email" autoComplete="username" required maxLength={254} />
                    <label htmlFor="loginPassword">Password</label>
                    <input
                      id="loginPassword"
                      name="password"
                      type="password"
                      autoComplete="current-password"
                      required
                      maxLength={72}
                    />
                    <button type="submit" className="button button-primary" disabled={busy}>
                      {busy ? 'Signing in…' : authMode === 'admin' ? 'Continue to verification' : 'Sign in'}
                    </button>
                  </form>
                )}
                {authMode === 'customer' && (
                  <p className="auth-switch">
                    {registering ? 'Already have an account?' : 'New to BookTix?'}{' '}
                    <button
                      type="button"
                      className="text-button inline"
                      onClick={() => { setRegistering(!registering); setError(''); setNotice('') }}
                    >
                      {registering ? 'Sign in' : 'Create an account'}
                    </button>
                  </p>
                )}
                {authMode === 'admin' && (
                  <Invitation />
                )}
              </>
            )}
          </section>
        )}

        {activeSection === 'account' && account?.role === 'CUSTOMER' && (
          <section className="dashboard" aria-label="Customer account">
            <BookingHistory key={account.accountId + '-' + historyVersion} />
            <CustomerDesk key={account.accountId} updated={() => setHistoryVersion(v => v + 1)} />
            <article className="panel">
              <div className="panel-heading">
                <div>
                  <p className="eyebrow">ACCOUNT DETAILS</p>
                  <h2>Your profile</h2>
                </div>
              </div>
              <form className="form" onSubmit={updateProfile}>
                <label htmlFor="profileName">Full name</label>
                <input id="profileName" name="fullName" defaultValue={account.fullName ?? ''} required maxLength={150} />
                <label htmlFor="profileEmail">Email</label>
                <input id="profileEmail" type="email" value={account.email} readOnly />
                <label htmlFor="profilePhone">Phone</label>
                <input id="profilePhone" name="phone" type="tel" defaultValue={account.phone ?? ''} maxLength={30} />
                <button type="submit" className="button button-secondary" disabled={busy}>Save profile</button>
              </form>
            </article>

            <article className="panel">
              <p className="eyebrow">KEEP IT SECURE</p>
              <h2>Change password</h2>
              <p className="muted">Confirm your current password. Other active sessions will be revoked.</p>
              <form className="form" onSubmit={changePassword}>
                <label htmlFor="currentPassword">Current password</label>
                <input id="currentPassword" name="currentPassword" type="password" autoComplete="current-password" required maxLength={72} />
                <label htmlFor="newPassword">New password</label>
                <input id="newPassword" name="newPassword" type="password" autoComplete="new-password" required minLength={12} maxLength={72} />
                <button type="submit" className="button button-secondary" disabled={busy}>Update password</button>
              </form>
            </article>

            <article className="panel panel-wide">
              <div className="panel-heading">
                <div>
                  <p className="eyebrow">ACCOUNT SECURITY</p>
                  <h2>Active sessions</h2>
                </div>
                <div className="button-row">
                  <button type="button" className="button button-quiet" onClick={loadSessions} disabled={busy}>Refresh</button>
                  <button type="button" className="button button-secondary" onClick={revokeOtherSessions} disabled={busy}>Sign out other sessions</button>
                </div>
              </div>
              {sessions.length === 0 ? (
                <p className="muted">Select Refresh to view active sessions on your account.</p>
              ) : (
                <ul className="session-list">
                  {sessions.map((session) => (
                    <li key={session.sessionId}>
                      <div>
                        <strong>{session.device} · {session.browser}</strong>
                        <span>{session.approximateLocation} · Signed in {formatDate(session.loginAt)}</span>
                      </div>
                      <span className={session.current ? 'current-badge' : 'session-badge'}>
                        {session.current ? 'This device' : 'Active'}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </article>
          </section>
        )}

        {activeSection === 'account'
          && (account?.role === 'BRANCH_ADMIN' || account?.role === 'SUPER_ADMIN') && (
          <section className="dashboard" aria-label="Administrator account">
            <OperationsDesk role={account.role} />
            {account.role === 'SUPER_ADMIN' && <MonitoringDesk />}
            <CinemaDesk key={account.accountId} global={account.role === 'SUPER_ADMIN'} />
            <article className="panel">
              <p className="eyebrow">ADMINISTRATOR ACCOUNT</p>
              <h2>{formatRole(account.role)} access</h2>
              <p className="muted">Every administrator session has passed password and second-factor verification. Permissions are checked by the server on each request.</p>
              <button type="button" className="button button-secondary" onClick={createRecoveryCodes} disabled={busy}>
                Generate new recovery codes
              </button>
              {recoveryCodes.length > 0 && (
                <div className="recovery-list">
                  <strong>Store these codes securely. Each works once.</strong>
                  <ul>{recoveryCodes.map((code) => <li key={code}><code>{code}</code></li>)}</ul>
                </div>
              )}
            </article>
            <article className="panel">
              <p className="eyebrow">BRANCH SCOPE</p>
              <h2>Authorized branches</h2>
              {account.role === 'SUPER_ADMIN' ? (
                <button type="button" className="button button-secondary" onClick={showAllBranches} disabled={busy}>View all branches</button>
              ) : (
                <form className="form compact-form" onSubmit={showBranch}>
                  <label htmlFor="branchId">Branch ID</label>
                  <input id="branchId" inputMode="numeric" value={branchId} onChange={(event) => setBranchId(event.target.value)} required pattern="[0-9]+" />
                  <button type="submit" className="button button-secondary" disabled={busy}>View assigned branch</button>
                </form>
              )}
              {branches.length > 0 && (
                <ul className="branch-list">
                  {branches.map((branch) => (
                    <li key={branch.branchId}>
                      <strong>{branch.name}</strong>
                      <span>{branch.address} · {branch.status}</span>
                    </li>
                  ))}
                </ul>
              )}
            </article>
          </section>
        )}
      </div>
      <footer className="footer">
        <span>BookTix</span>
        <a href="#about">About</a><a href="#contact">Contact us</a>
      </footer>
    </main>
  )
}

function formatRole(role: AccountProfile['role']) {
  return role.split('_').map((part) => part[0] + part.slice(1).toLowerCase()).join(' ')
}

function formatDate(value: string) {
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value))
}

function messageFor(error: unknown) {
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.'
}

export default App
