import { useEffect, useRef, useState } from 'react'
import { apiRequest } from './api'
import './Tickets.css'

type Pass = {
  booking: number; seatId: number; title: string; city: string; branch: string; screen: string
  start: string; seat: string; total: number; payment: string; bookingStatus: string; status: string
}
type Screening = { id: number; title: string; screen: string; start: string }
type Decision = { accepted: boolean; result: string; seat: string | null }
const bookings = '/api/v1/account/bookings'
const admission = '/api/v1/admin/admission/'
const time = (start: string) => new Date(start).toLocaleString('en-GB', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Karachi',
}) + ' PKT'

function SeatTicket({ pass }: { pass: Pass }) {
  const [failed, setFailed] = useState(false)
  const [open, setOpen] = useState(false)
  const path = bookings + '/seats/' + pass.seatId
  const ready = ['VALID', 'READY', 'USED'].includes(pass.status)
  return <div className="ticket-seat">
    <div className="ticket-line">
      <strong>Seat {pass.seat} · {pass.status === 'READY' ? 'Available' : pass.status}</strong>
      {ready && <>
        <button className="button button-secondary" aria-expanded={open}
          onClick={() => { setOpen(!open); setFailed(false) }}>{open ? 'Hide QR' : 'Show QR'}</button>
        <a className="button button-primary" download href={path + '/pdf'}>Download PDF</a>
      </>}
    </div>
    {open && (failed ? <p role="alert">Ticket unavailable. Refresh your booking history.</p> :
      <img className="ticket-qr" src={path + '/qr'} alt={'Ticket QR for seat ' + pass.seat}
        onError={() => setFailed(true)} />)}
  </div>
}

export function BookingHistory() {
  const [rows, setRows] = useState<Pass[]>([])
  const [message, setMessage] = useState('Loading bookings…')
  const [revision, setRevision] = useState(0)
  useEffect(() => {
    let active = true
    apiRequest<Pass[]>(bookings).then(data => {
      if (!active) return
      setRows(data)
      setMessage(data.length ? '' : 'Your bookings will appear here after checkout.')
    }).catch(() => { if (active) setMessage('Could not load bookings. Please refresh.') })
    return () => { active = false }
  }, [revision])
  const groups = new Map<number, Pass[]>()
  for (const pass of rows) {
    const seats = groups.get(pass.booking) ?? []
    seats.push(pass)
    groups.set(pass.booking, seats)
  }
  return <article className="panel panel-wide">
    <div className="panel-heading">
      <div><p className="eyebrow">MY TICKETS</p><h2>Booking history</h2></div>
      <button className="button button-secondary" onClick={() => {
        setRows([]); setMessage('Loading bookings…'); setRevision(revision + 1)
      }}>Refresh</button>
    </div>
    <p role="status">{message}</p>
    {Array.from(groups, ([id, seats]) => {
      const first = seats[0]
      return <details className="ticket-order" key={id}>
        <summary>#{id} · {first.title} · {first.bookingStatus} · {time(first.start)}</summary>
        <p>{first.city} · {first.branch} · {first.screen}</p>
        <p>Booking total PKR {first.total.toFixed(2)} · Simulated payment {first.payment}</p>
        {seats.map(pass => <SeatTicket key={pass.seatId} pass={pass} />)}
      </details>
    })}
  </article>
}

export function Admission({ branch }: { branch: number }) {
  const [shows, setShows] = useState<Screening[]>([])
  const [show, setShow] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('Loading screenings…')
  const [accepted, setAccepted] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  useEffect(() => {
    let active = true
    apiRequest<Screening[]>(admission + 'branches/' + branch).then(data => {
      if (!active) return
      setShows(data)
      setMessage(data.length ? '' : 'No current or upcoming screenings.')
    }).catch(() => { if (active) setMessage('Screenings unavailable. Refresh to retry.') })
    return () => { active = false }
  }, [branch])

  async function verify(code: string) {
    if (busy || !show || !code) return
    setBusy(true)
    setAccepted(false)
    setMessage('Checking online…')
    try {
      const result = await apiRequest<Decision>(admission + show, { method: 'POST', body: { code } })
      setAccepted(result.accepted)
      setMessage(result.accepted ? 'Admit · Seat ' + result.seat : 'Entry denied · ' + result.result.replaceAll('_', ' '))
    } catch {
      setMessage('Verification unavailable. Do not admit. Check the connection and session.')
    } finally {
      setBusy(false)
      requestAnimationFrame(() => input.current?.focus())
    }
  }

  return <form className="form" onSubmit={event => {
    event.preventDefault()
    if (!input.current) return
    const code = input.current.value.trim()
    input.current.value = ''
    void verify(code)
  }}>
    <label>Screening
      <select required value={show} disabled={busy} onChange={event => {
        setShow(event.target.value); setMessage(''); setAccepted(false)
        if (input.current) input.current.value = ''
        requestAnimationFrame(() => input.current?.focus())
      }}>
        <option value="">Select a screening</option>
        {shows.map(s => <option key={s.id} value={s.id}>{time(s.start)} · {s.title} · {s.screen}</option>)}
      </select>
    </label>
    <label>Scan QR with a connected reader, then press Enter
      <input type="password" ref={input} autoComplete="off" required maxLength={256}
        disabled={busy || !show} onInput={() => { setMessage(''); setAccepted(false) }} />
    </label>
    <button disabled={busy || !show}>Verify admission</button>
    <strong role="status" className={accepted ? 'scan-ok' : 'scan-notice'}>{message}</strong>
  </form>
}
