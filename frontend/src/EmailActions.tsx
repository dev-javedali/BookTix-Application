import { useState } from 'react'
import type { FormEvent } from 'react'
import { apiRequest } from './api'

export function EmailRequest({email}: {email?:string}) {
  const [status,setStatus]=useState('')
  const [busy,setBusy]=useState(false)
  async function send(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    setBusy(true)
    try {
      await apiRequest('/api/v1/auth/email/request',{method:'POST',body:{email:email ?? form.get('email'),reset:!email}})
      setStatus('If eligible, check your inbox for a link valid for 30 minutes.')
    } catch { setStatus('Email delivery is unavailable. Please contact support.') }
    finally { setBusy(false) }
  }
  return <details className="care" open={!!email}><summary>{email?'Verify your email before booking':'Forgot your password?'}</summary>
    <form onSubmit={send}>{!email && <label>Account email<input name="email" type="email" required autoComplete="email"/></label>}
      <button disabled={busy}>{email?'Send verification link':'Send password reset link'}</button>
    </form><p role="status">{status}</p></details>
}

export function EmailLink() {
  const [params]=useState(()=>new URLSearchParams(location.hash.slice(1)))
  const [error,setError]=useState('')
  const [busy,setBusy]=useState(false)
  const reset=params.has('reset')
  async function complete(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true)
    try {
      const token=params.get(reset?'reset':'verify')
      const password=new FormData(event.currentTarget).get('password')
      await apiRequest('/api/v1/auth/email/complete',{method:'POST',body:{token,password}})
      location.replace(reset?'/login':'/account')
    } catch { setError('This link may have expired or already been used. Request a new one.') }
    finally { setBusy(false) }
  }
  return <main className="shell"><section className="content">
    <div className="auth-card"><a href="/">BookTix</a>
      <h2>{reset?'Reset your password':'Confirm your email'}</h2>
      <form className="form" onSubmit={complete}>
        {reset && <label>New password<input required type="password" name="password" minLength={12} maxLength={72} autoComplete="new-password"/></label>}
        <button className="button button-primary" disabled={busy}>{reset?'Save password':'Verify email'}</button>
        <p role="status">{error}</p>
      </form></div></section></main>
}
