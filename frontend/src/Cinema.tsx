import { BranchDesk, CancelShow } from './Aftercare'
import { Admission } from './Tickets'
import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, apiRequest } from './api'
import type { AccountProfile } from './api'
import './Cinema.css'
import { bundledPoster } from './artwork'

const root = '/api/v1/admin/cinema'
const errorText = (e: unknown) => (e instanceof Error ? e.message : 'Request failed. Please try again.')
const input = (form: FormData, field: string) => String(form.get(field) ?? '')
const pkTime = (date: Date) => new Date(date.getTime() + 5 * 3600000).toISOString().slice(0, 16)

type Location = { city: string; branch_id: number; name: string; address: string }
type Branch = Location & { revision: number; city_id: number; status: string }
type Listing = {
  screening_id: number
  title: string
  premium_price?: number
  vip_price?: number
  price: number
  branch: string
  city: string
  branch_id: number
  screen: string
  time: string
  description: string
  available: number
  movie_id: number
}
type Schedule = { locations: Location[]; shows: Listing[] }
type Directory = {
  branches: Branch[]
  cities: { city_id: number; name: string }[]
  staff: { account_id: number; email: string; status: string }[]
}
type Show = {
  screening_id: number
  screen_id: number
  movie_id: number
  title: string
  start: string
  premium_price?: number
  vip_price?: number
  price: number
}
type Details = {
  branch: Branch
  assigned: number[]
  movies: { movie_id: number; title: string; enabled: boolean; duration_min: number; description: string }[]
  screens: { screen_id: number; name: string }[]
  seats: { seat_id: number; screen_id: number; label: string; seat_type: string; status: string }[]
  shows: Show[]
  policies: { version: number; cancellation: number; transfer: number; decision: string }[]
}

type SeatHold = { holdId: number; expiresAt: string; total: number; seats: string[]; seatIds?: number[] }

function readSession<T>(key: string): T | null {
  try {
    return JSON.parse(sessionStorage.getItem(key) ?? 'null')
  } catch {
    return null
  }
}

type PendingPayment = { holdId: number; key: string; simulation: 'APPROVE' | 'DECLINE' }

function SeatPreview({ show, date, account }: { show: Listing; date: string; account: AccountProfile | null }) {
  const id = show.screening_id
  const storageKey = 'booktix.checkout.' + account?.accountId + '.' + id
  const [pending, setPending] = useState(() => readSession<PendingPayment>(storageKey))
  const holdKey = storageKey + '.hold'
  const [receipt, setReceipt] = useState('')
  const [confirmed, setConfirmed] = useState(false)
  const [seats,setSeats]=useState<{seat_id:number;label:string;seat_type:string;state:string;price:number}[]>([])
  const [hold, setHold] = useState(() => readSession<SeatHold>(holdKey) ?? undefined)
  const [selected,setSelected]=useState<number[]>(() => hold?.seatIds ?? [])
  useEffect(() => {
    if (hold) sessionStorage.setItem(holdKey, JSON.stringify(hold))
    else sessionStorage.removeItem(holdKey)
  }, [hold, holdKey])
  const [message,setMessage]=useState('')
  const [busy,setBusy]=useState(false)
  const [remaining,setRemaining]=useState(0)

  useEffect(() => {
    if (!hold) return
    const update = () => setRemaining(Math.max(0,Math.ceil((Date.parse(hold.expiresAt)-Date.now())/1000)))
    const initial = window.setTimeout(update, 0)
    const interval = window.setInterval(update,1000)
    return () => { window.clearTimeout(initial); window.clearInterval(interval) }
  }, [hold])

  useEffect(() => {
    if (!hold) return
    const remaining = Date.parse(hold.expiresAt) - Date.now()
    const timer = window.setTimeout(() => {
      setHold(undefined)
      setSelected([])
      setMessage('Your seat hold expired. Refresh the seats and select again.')
      apiRequest<typeof seats>('/api/v1/showtimes/' + id + '/seats')
        .then(setSeats)
        .catch((error) => setMessage(errorText(error)))
    }, Math.max(0, remaining) + 250)
    return () => window.clearTimeout(timer)
  }, [hold, id])

  async function load() {
    if (account?.role !== 'CUSTOMER') return
    setMessage('Checking seats…')
    try { setSeats(await apiRequest<typeof seats>('/api/v1/showtimes/'+id+'/seats')); if (!hold) setSelected([]); setMessage('') }
    catch(e) { setMessage(errorText(e)) }
  }
  async function createHold() {
    setBusy(true)
    try {
      const result=await apiRequest<SeatHold>(
        '/api/v1/showtimes/'+id+'/holds',{method:'POST',body:{seatIds:selected}})
      setConfirmed(false); setReceipt(''); setHold(result)
      setSeats(await apiRequest<typeof seats>('/api/v1/showtimes/'+id+'/seats'))
      setSelected(result.seatIds ?? [])
      setMessage('Seats held temporarily. Continue to checkout before expiry.')
    } catch(e) { await load(); setMessage(errorText(e)) }
    finally { setBusy(false) }
  }
  async function replaceHold() {
    if (!hold) return
    setBusy(true)
    try {
      const result = await apiRequest<SeatHold>('/api/v1/holds/'+hold.holdId,{method:'PUT',body:{seatIds:selected}})
      setConfirmed(false)
      setHold(result)
      setSeats(await apiRequest<typeof seats>('/api/v1/showtimes/'+id+'/seats'))
      setSelected(result.seatIds ?? [])
      setMessage('Seat selection updated. Your original expiry deadline has not changed.')
    } catch(e) { setMessage(errorText(e)); await load() }
    finally { setBusy(false) }
  }

  async function releaseHold() {
    if(!hold) return
    setBusy(true)
    try { await apiRequest('/api/v1/holds/'+hold.holdId,{method:'DELETE'}); setHold(undefined); setSelected([]); setMessage('Hold released.'); await load() }
    catch(e) { setMessage(errorText(e)) }
    finally { setBusy(false) }
  }
  async function pay(attempt: PendingPayment) {
    setBusy(true)
    setMessage('')
    try {
      sessionStorage.setItem(storageKey, JSON.stringify(attempt))
      setPending(attempt)
      const result = await apiRequest<{ bookingId: number | null; total: number }>(
        '/api/v1/holds/' + attempt.holdId + '/checkout', {
          method: 'POST',
          requestKey: attempt.key,
          body: { branchId: show.branch_id, simulation: attempt.simulation },
        },
      )
      sessionStorage.removeItem(storageKey)
      setPending(null)
      if (result.bookingId === null) {
        setMessage('Payment declined. Retry before the original hold expires.')
      } else {
        setHold(undefined)
        setSelected([])
        setReceipt('Booking #' + result.bookingId + ' confirmed · PKR ' + result.total.toFixed(2) + ' · Open Account → Booking history for QR and PDF tickets.')
        await load()
      }
    } catch (error) {
      if (error instanceof ApiError && [400, 404, 409].includes(error.status)) {
        sessionStorage.removeItem(storageKey)
        setPending(null)
      }
      setMessage(errorText(error))
    } finally {
      setBusy(false)
    }
  }

  const selectionMatchesHold = !!hold && (hold.seatIds ?? []).length === selected.length && (hold.seatIds ?? []).every(id => selected.includes(id))
  const remainingMinutes = Math.floor(remaining/60)
  const remainingSeconds = String(remaining%60).padStart(2,'0')

  const rows = new Map<string, typeof seats>()
  for (const seat of seats) {
    const row = seat.label.match(/^[A-Za-z]+/)?.[0] ?? ''
    if (!rows.has(row)) rows.set(row, [])
    rows.get(row)?.push(seat)
  }
  return <details className="seat-preview"  onToggle={e=>{if(e.currentTarget.open) void load()}}>
    <summary>Select seats</summary>
    {!account && <a className="action" href="/login">Sign in to select seats</a>}
    {account && account.role !== 'CUSTOMER' && <p>Use a customer account to book seats.</p>}
    {account?.role==='CUSTOMER' && !account.emailVerified && <p><a href="/account">Verify your email in Account</a> before holding seats.</p>}
    {account?.role==='CUSTOMER' && <>
      <div className="booking-layout"><div className="auditorium">
      <div className="seat-screen">SCREEN</div>
      <div className="seat-picker" role="region" aria-label="Seat map" tabIndex={0}>{Array.from(rows, ([row, group]) =>
        <div className="seat-row" key={row}>
        {group.sort((a,b) => a.label.localeCompare(b.label, 'en', {numeric:true})).map(seat=>{
        const chosen=selected.includes(seat.seat_id)
        const ownHeld=!!hold?.seatIds?.includes(seat.seat_id)
        return <button type="button" key={seat.seat_id} data-state={chosen?'SELECTED':seat.state}
          aria-label={seat.label + ' ' + seat.seat_type + ' ' + (chosen ? 'selected' : seat.state)}
          title={seat.label + ' · ' + seat.seat_type + ' · PKR ' + seat.price}
          aria-pressed={chosen} disabled={busy||!!pending||(!chosen && selected.length >= 12)||(seat.state!=='AVAILABLE'&&!chosen&&!ownHeld)}
          onClick={()=>setSelected(current=>chosen?current.filter(x=>x!==seat.seat_id):current.length<12?[...current,seat.seat_id]:current)}>
          {seat.label}<small>{seat.seat_type}</small>
        </button>
      })}</div>)}</div>
      <div className="seat-legend"><span>Available</span><span>Selected</span><span>Held</span><span>Booked</span><span>Blocked</span></div>
      </div><div className="selection">
      <h3>Selected tickets · {selected.length}/12</h3>
      <div className="ticket-chips">{seats.filter(s=>selected.includes(s.seat_id)).map(s=>
        <button type="button" key={s.seat_id} disabled={busy || !!pending} aria-label={'Remove ' + s.label}
          onClick={()=>setSelected(ids=>ids.filter(id=>id!==s.seat_id))}>{s.label} · PKR {s.price} ×</button>)}</div>
      <p>Subtotal · PKR {(seats.filter(s=>selected.includes(s.seat_id)).reduce((sum,s)=>sum+s.price,0)).toLocaleString('en-PK')}</p>
      <button type="button" disabled={busy||!!pending||!selected.length||!account.emailVerified} onClick={()=>void (hold?replaceHold():createHold())}>
        {busy?'Please wait…':hold?'Update held seats':'Hold selected seats'}
      </button>
      {hold && <div className="hold-summary"><b>Hold #{hold.holdId}</b> · {hold.seats.join(', ')} · PKR {Number(hold.total).toFixed(2)}
        <p>Expires: {new Date(hold.expiresAt).toLocaleString()}</p>
        <p>Time remaining: {remainingMinutes}:{remainingSeconds}</p>
        <p>{show.title} · {date} · {show.time} PKT · {show.screen}</p>
        <label>
          <input type="checkbox" checked={confirmed} disabled={busy || !!pending}
            onChange={event => setConfirmed(event.target.checked)} />
          I confirm {show.city} · {show.branch}
        </label>
        <p>Simulated payment only. No money will be charged.</p>
        {!pending && <div className="checkout-actions">
          <button type="button" disabled={busy || !confirmed || !selectionMatchesHold}
            onClick={() => void pay({ holdId: hold.holdId, key: crypto.randomUUID(), simulation: 'APPROVE' })}>
            Confirm booking · PKR {hold.total.toFixed(2)}
          </button>
          <button type="button" disabled={busy || !confirmed || !selectionMatchesHold}
            onClick={() => void pay({ holdId: hold.holdId, key: crypto.randomUUID(), simulation: 'DECLINE' })}>
            Simulate decline
          </button>
          <button type="button" disabled={busy} onClick={() => void releaseHold()}>Release hold</button>
        </div>}
      </div>}
      <button type="button" disabled={busy || !!pending} onClick={()=>void load()}>Refresh seats</button>
      </div></div>
    </>}
    {pending && account?.role === 'CUSTOMER' && (
      <button type="button" disabled={busy} onClick={() => void pay(pending)}>
        {busy ? 'Processing…' : 'Retry interrupted request'}
      </button>
    )}
    {receipt && <p role="status">{receipt}</p>}
    <span role="status">{message}</span>
  </details>
}

export function Showtimes({ account, initialTitle }: { account: AccountProfile | null, initialTitle: string }) {
  const [today] = useState(() => pkTime(new Date()).slice(0, 10))
  const days = Array.from({length: 7}, (_,i) => pkTime(new Date(Date.parse(today) + i*86400000)).slice(0,10))
  const params = new URLSearchParams(location.hash.split('?')[1])
  const [date, setDate] = useState(params.get('day') || today)
  const [city, setCity] = useState(params.get('city') || '')
  const [retry,setRetry] = useState(0)
  const [branch, setBranch] = useState('')
  const [search, setSearch] = useState(initialTitle)
  const [schedule, setSchedule] = useState<Schedule>()
  const [error, setError] = useState('')
  useEffect(() => {
    let live = true
    if (date)
      apiRequest<Schedule>('/api/v1/showtimes?date=' + encodeURIComponent(date))
        .then((data) => {
          if (live) {
            setSchedule(data)
            setError('')
          }
        })
        .catch((e) => {
          if (live) setError(errorText(e))
        })
    return () => {
      live = false
    }
  }, [date,retry])
  const locations = schedule?.locations ?? []
  const shows = schedule?.shows.filter(
    (s) =>
      (!city || s.city === city) &&
      (!branch || String(s.branch_id) === branch) &&
      s.title.toLowerCase().includes(search.trim().toLowerCase()),
  )
  return (
    <section className="panel cinema times">
      <p className="eyebrow">AT THE CINEMA · PKT</p>
      <h1>Showtimes</h1>
      <div className="days">{days.map(day =>
        <button key={day} aria-pressed={date === day} onClick={()=>{
          if(day !== date) { setSchedule(undefined); setError(''); setDate(day) }
        }}>
          {new Date(day+'T12:00:00').toLocaleDateString('en', {weekday:'short'})}
          <b>{day.slice(-2)}</b>
        </button>)}</div>
      <div className="cin-row">
        <label>
          City
          <select
            value={city}
            onChange={(e) => {
              setCity(e.target.value)
              setBranch('')
            }}
          >
            <option value="">All cities</option>
            {[...new Set(locations.map((b) => b.city))].map((name) => (
              <option key={name}>{name}</option>
            ))}
          </select>
        </label>
        <label>
          Branch
          <select value={branch} onChange={(e) => setBranch(e.target.value)}>
            <option value="">All branches</option>
            {locations
              .filter((b) => !city || b.city === city)
              .map((b) => (
                <option key={b.branch_id} value={b.branch_id}>
                  {b.name} · {b.city}
                </option>
              ))}
          </select>
        </label>
        <label>
          Date
          <input
            type="date" min={today}
            value={date}
            onChange={(e) => {
              setSchedule(undefined)
              setError('')
              setDate(e.target.value)
            }}
          />
        </label>
        <label>
          Movie
          <input
            type="search"
            list="scheduled-movies"
            placeholder="Search by title"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </label>
        <button
          onClick={() => {
            setCity('')
            setBranch('')
            setSearch('')
          }}
        >
          Clear filters
        </button>
      </div>
      <datalist id="scheduled-movies">{[...new Set(schedule?.shows.map(s=>s.title))].map(t=><option value={t} key={t}/>)}</datalist>
      {error && <button onClick={()=>{setError('');setRetry(n=>n+1)}}>Retry schedule</button>}
      <div aria-live="polite">
        {error ||
          (!date
            ? 'Choose a date.'
            : !shows
              ? 'Loading showtimes…'
              : !shows.length
                ? 'No matching shows. Try another branch, date or title.'
                : shows.map((s) => (
                    <article className="show-card" key={s.screening_id}>
                      <strong>{s.time}</strong>
                      <div>
                        {bundledPoster(s.title) && <img className="listing-art" src={bundledPoster(s.title)} alt="" />}
                        <b>{s.title}</b>
                        <p>
                          {s.city} · {s.branch} · {s.screen}
                        </p>
                        <details>
                          <summary>Movie details</summary>
                          {s.description}
                        </details>
                      </div>
                      <div>
                        Standard PKR {s.price.toFixed(2)}
                        {s.premium_price != null && <p>Premium PKR {s.premium_price}</p>}
                        {s.vip_price != null && <p>VIP PKR {s.vip_price}</p>}
                        <p>{s.available ? s.available + ' available' : 'No seats available'}</p>
                      </div>
                      <SeatPreview key={account?.accountId ?? 'guest'} show={s} date={date} account={account} />
                    </article>
                  )))}
      </div>
    </section>
  )
}

function newSecret() {
  return Array.from(
    crypto.getRandomValues(new Uint8Array(32)),
    (n) => 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'[n & 31],
  ).join('')
}

export function Invitation() {
  const [secret, setSecret] = useState(newSecret)
  const [codes, setCodes] = useState<string[]>([])
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  async function accept(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const form = e.currentTarget
    setBusy(true)
    try {
      const recovery = await apiRequest<string[]>('/api/v1/auth/branch-invitations/accept', {
        method: 'POST',
        body: { ...Object.fromEntries(new FormData(form)), secret },
      })
      form.reset()
      setCodes(recovery)
      setSecret(newSecret())
      setNote('Account activated. Sign in above with your email and password.')
    } catch (err) {
      setNote(errorText(err))
    } finally {
      setBusy(false)
    }
  }
  return (
    <details className="cinema">
      <summary>Activate staff invitation</summary>
      {codes.length > 0 && <div role="status"><b>Save your single-use recovery codes now</b>
        {codes.map(code => <code key={code}>{code}</code>)}</div>}
      <form onSubmit={accept}>
        <label>
          Invitation code
          <input required name="token" autoComplete="off" />
        </label>
        <label>
          New password
          <input
            required
            type="password"
            autoComplete="new-password"
            name="password"
            minLength={12}
            maxLength={72}
          />
        </label>
        <p>
          Enter this setup key in your authenticator app, then enter the current code. Keep the key private.
        </p>
        <code>{secret}</code>
        <label>
          Authenticator code
          <input name="code" required pattern="[0-9]{6}" inputMode="numeric" />
        </label>
        <button disabled={busy}>Activate account</button>
        <span role="status">{note}</span>
      </form>
    </details>
  )
}

function BranchFields({ directory, branch }: { directory: Directory; branch?: Branch }) {
  return (
    <>
      <label>
        City
        <select name="city" required defaultValue={branch?.city_id}>
          {directory.cities.map((c) => (
            <option key={c.city_id} value={c.city_id}>
              {c.name}
            </option>
          ))}
        </select>
      </label>
      <label>
        Branch name
        <input required name="name" maxLength={150} defaultValue={branch?.name} />
      </label>
      <label>
        Address
        <input required name="address" maxLength={500} defaultValue={branch?.address} />
      </label>
      <label>
        Availability
        <select name="status" defaultValue={branch?.status ?? 'ACTIVE'}>
          <option value="ACTIVE">Available</option>
          <option value="INACTIVE">Unavailable</option>
        </select>
      </label>
      <button>{branch ? 'Save branch' : 'Create branch'}</button>
    </>
  )
}

export function CinemaDesk({ global }: { global: boolean }) {
  const [directory, setDirectory] = useState<Directory>()
  const [details, setDetails] = useState<Details>()
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const [token, setToken] = useState('')
  const [screenId, setScreenId] = useState(0)
  const branch = details?.branch
  const screen = details?.screens.find((s) => s.screen_id === screenId) ?? details?.screens[0]

  async function refresh(id?: number) {
    setBusy(true)
    setNotice('')
    try {
      const next = await apiRequest<Directory>(root)
      const selected = next.branches.find((b) => b.branch_id === id) ?? next.branches[0]
      setDirectory(next)
      setDetails(selected ? await apiRequest<Details>(root + '/' + selected.branch_id) : undefined)
    } catch (e) {
      setDirectory(undefined)
      setDetails(undefined)
      setNotice(errorText(e))
    } finally {
      setBusy(false)
    }
  }

  async function save(path: string, body?: unknown, method = 'POST', local = true) {
    setBusy(true)
    setNotice('')
    setToken('')
    const base = local ? root + '/' + branch?.branch_id : root
    const revision = local ? (path.includes('?') ? '&' : '?') + 'revision=' + branch?.revision : ''
    try {
      const result = await apiRequest<{ id: number } | string>(base + path + revision, { method, body })
      if (typeof result === 'string') setToken(result)
      const id = path === '/branches' && typeof result !== 'string' ? result.id : branch?.branch_id
      await refresh(id)
      setNotice((previous) => previous || 'Changes saved.')
    } catch (e) {
      setNotice(errorText(e))
    } finally {
      setBusy(false)
    }
  }

  function submit(action: (data: FormData) => void) {
    return (e: FormEvent<HTMLFormElement>) => {
      e.preventDefault()
      action(new FormData(e.currentTarget))
    }
  }
  function branchBody(f: FormData) {
    return {
      name: f.get('name'),
      address: f.get('address'),
      city: Number(f.get('city')),
      active: f.get('status') === 'ACTIVE',
    }
  }
  function showForm(show?: Show) {
    if (!screen || !details) return null
    const path = '/screens/' + screen.screen_id + '/shows' + (show ? '/' + show.screening_id : '')
    return (
      <form
        className="cin-row"
        onSubmit={submit((f) =>
          save(
            path,
            {
              movie: Number(f.get('movie')),
              start: input(f, 'start') + ':00+05:00',
              price: Number(f.get('price')),
              premiumPrice: f.get('premium') || null, vipPrice: f.get('vip') || null,
            },
            show ? 'PUT' : 'POST',
          ),
        )}
      >
        <label>
          Movie
          <select required name="movie" defaultValue={show?.movie_id}>
            {details.movies.map((m) => (
              <option key={m.movie_id} value={m.movie_id} disabled={!m.enabled}>
                {m.title} · {m.duration_min} min
              </option>
            ))}
          </select>
        </label>
        <label>
          Start (PKT)
          <input
            type="datetime-local"
            required
            name="start"
            defaultValue={show && pkTime(new Date(show.start))}
          />
        </label>
        <label>
          Price (PKR)
          <input
            type="number"
            required
            min="0"
            max="9999999999.99"
            step="0.01"
            name="price"
            defaultValue={show?.price ?? 800}
          />
        </label>
        <label>Premium (PKR)<input type="number" name="premium" min="0" step=".01" defaultValue={show ? show.premium_price : 1200} placeholder="Standard rate" /></label>
        <label>VIP (PKR)<input type="number" name="vip" min="0" step=".01" defaultValue={show ? show.vip_price : 1600} placeholder="Standard rate" /></label>
        <button>{show ? 'Update show'  : 'Schedule show'}</button>
      </form>
    )
  }

  return (
    <article className="panel panel-wide cinema">
      <p className="eyebrow">{global ? 'SYSTEM-WIDE · SUPER ADMIN' : 'ASSIGNED BRANCHES'}</p>
      <div className="cin-row">
        <h2>Cinema management</h2>
        <button disabled={busy} onClick={() => refresh(branch?.branch_id)}>
          {directory ? 'Refresh' : 'Open workspace'}
        </button>
      </div>
      <p role="status">{busy ? 'Working…' : notice}</p>
      {directory && (
        <fieldset disabled={busy}>
          {global && (
            <>
              <details>
                <summary>Cities and new branches</summary>
                <form
                  className="cin-row"
                  onSubmit={submit((f) => save('/cities', { name: f.get('name') }, 'POST', false))}
                >
                  <label>
                    City name
                    <input name="name" required maxLength={120} />
                  </label>
                  <button>Add city</button>
                </form>
                <form
                  className="cin-row"
                  onSubmit={submit((f) => save('/branches', branchBody(f), 'POST', false))}
                >
                  <BranchFields directory={directory} />
                </form>
              </details>
              <details>
                <summary>Staff invitations and access</summary>
                <form
                  className="cin-row"
                  onSubmit={submit((f) => save('/invitations', { email: f.get('email') }, 'POST', false))}
                >
                  <label>
                    Branch Admin email
                    <input type="email" required name="email" />
                  </label>
                  <button>Issue invitation</button>
                </form>
                {token && (
                  <div>
                    Share privately with the recipient. Valid for 24 hours. <code>{token}</code>
                    <button onClick={() => setToken('')}>Dismiss</button>
                  </div>
                )}
                {directory.staff.map((a) => (
                  <div key={a.account_id} className="cin-row">
                    <span>
                      {a.email} · {a.status}
                    </span>
                    <button
                      onClick={() => {
                        if (window.confirm('Revoke all access for ' + a.email + '?'))
                          void save('/staff/' + a.account_id + '/deactivate', undefined, 'POST', false)
                      }}
                    >
                      Deactivate
                    </button>
                  </div>
                ))}
              </details>
            </>
          )}
          {!branch || !details ? (
            <p>No branches available for this account.</p>
          ) : (
            <>
              <label>
                Working branch
                <select value={branch.branch_id} onChange={(e) => refresh(Number(e.target.value))}>
                  {directory.branches.map((b) => (
                    <option value={b.branch_id} key={b.branch_id}>
                      {b.city} · {b.name} (#{b.branch_id})
                    </option>
                  ))}
                </select>
              </label>
              <div key={branch.branch_id + '-' + branch.revision}>
                <h3>
                  {branch.name} · {branch.status}
                </h3>
                {global ? (
                  <>
                    <form className="cin-row" onSubmit={submit((f) => save('', branchBody(f), 'PUT'))}>
                      <BranchFields directory={directory} branch={branch} />
                    </form>
                    <h3>Branch assignments</h3>
                    {directory.staff
                      .filter((a) => a.status === 'ACTIVE')
                      .map((a) => {
                        const assigned = details.assigned.includes(a.account_id)
                        return (
                          <div key={a.account_id} className="cin-row">
                            <span>{a.email}</span>
                            <button
                              onClick={() =>
                                save('/staff/' + a.account_id + '?assigned=' + !assigned, undefined, 'PUT')
                              }
                            >
                              {assigned ? 'Revoke assignment' : 'Assign here'}
                            </button>
                            {assigned && directory.branches.length > 1 && (
                              <form
                                className="cin-row"
                                onSubmit={submit((f) => {
                                  const dest = directory.branches.find(
                                    (b) => b.branch_id === Number(f.get('destination')),
                                  )
                                  if (dest)
                                    void save(
                                      '/staff/' +
                                        a.account_id +
                                        '/move?destination=' +
                                        dest.branch_id +
                                        '&destinationRevision=' +
                                        dest.revision,
                                      undefined,
                                      'PUT',
                                    )
                                })}
                              >
                                <label>
                                  Move to
                                  <select required name="destination" defaultValue="">
                                    <option value="" disabled>
                                      Choose branch
                                    </option>
                                    {directory.branches
                                      .filter((b) => b.branch_id !== branch.branch_id)
                                      .map((b) => (
                                        <option key={b.branch_id} value={b.branch_id}>
                                          {b.city} · {b.name}
                                        </option>
                                      ))}
                                  </select>
                                </label>
                                <button>Reassign</button>
                              </form>
                            )}
                          </div>
                        )
                      })}
                  </>
                ) : (
                  branch.status === 'ACTIVE' && (
                    <>
                      <BranchDesk branch={branch.branch_id} />
                      <details>
                        <summary>Ticket admission</summary>
                        <Admission branch={branch.branch_id} />
                      </details>
                      <details>
                        <summary>Branch listings and availability</summary>
                        {details.movies.map((m) => (
                          <form
                            className="cin-row"
                            key={m.movie_id}
                            onSubmit={submit((f) =>
                              save('/movies/' + m.movie_id, { description: f.get('description'), enabled: f.has('enabled') }, 'PUT'),
                            )}
                          >
                            <label>
                              {m.title}
                              <textarea
                                name="description"
                                defaultValue={m.description}
                                required
                                maxLength={4000}
                              />
                            </label>
                            <label>Available<input type="checkbox" name="enabled" defaultChecked={m.enabled} /></label><button>Save listing</button>
                          </form>
                        ))}
                      </details>
                      <form
                        className="cin-row"
                        onSubmit={submit((f) => save('/screens', { name: f.get('name') }))}
                      >
                        <label>
                          New screen
                          <input required name="name" maxLength={100} />
                        </label>
                        <button>Add screen</button>
                      </form>
                      {screen && (
                        <div key={screen.screen_id}>
                          <div className="cin-row">
                            <label>
                              Screen
                              <select
                                value={screen.screen_id}
                                onChange={(e) => setScreenId(Number(e.target.value))}
                              >
                                {details.screens.map((s) => (
                                  <option value={s.screen_id} key={s.screen_id}>
                                    {s.name}
                                  </option>
                                ))}
                              </select>
                            </label>
                            <form
                              className="cin-row"
                              onSubmit={submit((f) =>
                                save('/screens/' + screen.screen_id, { name: f.get('name') }, 'PUT'),
                              )}
                            >
                              <label>
                                Screen name
                                <input required name="name" defaultValue={screen.name} maxLength={100} />
                              </label>
                              <button>Rename</button>
                            </form>
                          </div>
                          <h3>Seat layout · {screen.name}</h3>
                          <div className="cin-seats">
                            {details.seats
                              .filter((s) => s.screen_id === screen.screen_id)
                              .map((s) => (
                                <button
                                  key={s.seat_id}
                                  aria-pressed={s.status !== 'ACTIVE'}
                                  title={s.seat_type}
                                  onClick={() =>
                                    save(
                                      '/seats/' + s.seat_id + '?blocked=' + (s.status === 'ACTIVE'),
                                      undefined,
                                      'PUT',
                                    )
                                  }
                                >
                                  {s.label} · {s.status === 'ACTIVE' ? 'Block' : 'Unblock'}
                                </button>
                              ))}
                          </div>
                          <form
                            className="cin-row"
                            onSubmit={submit((f) =>
                              save('/screens/' + screen.screen_id + '/seats', {
                                label: f.get('label'),
                                type: f.get('type'),
                              }),
                            )}
                          >
                            <label>
                              Seat label
                              <input required name="label" placeholder="A1" maxLength={20} />
                            </label>
                            <label>
                              Seat type
                              <input required name="type" defaultValue="STANDARD" maxLength={30} />
                            </label>
                            <button>Add seat</button>
                          </form>
                          <h3>Upcoming shows · {screen.name}</h3>
                          {details.shows
                            .filter((s) => s.screen_id === screen.screen_id)
                            .map((s) => (
                              <details key={s.screening_id}>
                                <summary>
                                  {pkTime(new Date(s.start)).replace('T', ' ')} · {s.title} · PKR {s.price}
                                </summary>
                                {showForm(s)}
                                <CancelShow branch={branch.branch_id} show={s.screening_id} updated={() => refresh(branch.branch_id)} />
                              </details>
                            ))}
                          {showForm()}
                        </div>
                      )}
                      <h3>Propose deadlines</h3>
                      <form
                        className="cin-row"
                        onSubmit={submit((f) =>
                          save('/policies', {
                            cancellation: Number(f.get('cancel')),
                            transfer: Number(f.get('transfer')),
                          }),
                        )}
                      >
                        <label>
                          Cancellation (minutes before show)
                          <input type="number" name="cancel" required min="1" />
                        </label>
                        <label>
                          Transfer (minutes before show)
                          <input type="number" name="transfer" required min="0" />
                        </label>
                        <button>Submit for review</button>
                      </form>
                    </>
                  )
                )}
                <h3>Policy history</h3>
                {details.policies.map((p) => (
                  <div key={p.version} className="cin-row">
                    <span>
                      v{p.version} · Cancel {p.cancellation} min / Transfer {p.transfer} min before start ·{' '}
                      {p.decision}
                    </span>
                    {global && p.decision === 'PENDING' && (
                      <>
                        <button
                          onClick={() => save('/policies/' + p.version + '?approve=true', undefined, 'PUT')}
                        >
                          Approve
                        </button>
                        <button
                          onClick={() => save('/policies/' + p.version + '?approve=false', undefined, 'PUT')}
                        >
                          Reject
                        </button>
                      </>
                    )}
                  </div>
                ))}
              </div>
            </>
          )}
        </fieldset>
      )}
    </article>
  )
}
