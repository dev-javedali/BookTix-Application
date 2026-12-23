import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { apiRequest } from './api'
import './Aftercare.css'

type Thread = { support_id: number; subject: string; booking_id: number | null; status: string; branch: string
  city: string; reply_id: number; message: string; role: string; sent_at: string }
type Show = { screening_id: number; starts_at: string; price: number; branch: string; city: string; screen: string }
type Transfer = Show & { transfer_id: number; source_booking_id: number; destination_booking_id: number
  destination_screening_id: number; status: string; deadline: string; total: number; title: string
  request_reason: string; rejection_reason: string }
type Activity = { threads: Thread[]; transfers: Transfer[] }
type Customer = Activity & {
  terms: { booking_id: number; status: string; root: number; policy_id: number; total: number; cancel_until: string
    transfer_until: string; can_cancel: boolean; can_transfer: boolean; can_review: boolean }[]
  ledger: { booking_id: number; root: number; amount: number; kind: string; created_at: string }[]
  notices: { notice_id: number; message: string; seen: boolean; created_at: string }[]
  branches: { branch_id: number; city: string; name: string }[]
  bookings: { booking_id: number; branch_id: number }[]
}
type Review = { review_id: number; rating: number; comment: string }
type Monitoring = { threads: Thread[]; reviews: (Review & { hidden: boolean; title: string; reports: string })[]
  history: { target_id: string; actor_id: number; action: string; reason: string; event_at: string }[] }
type Post = (path: string, body: object, message: string) => Promise<void>
const account = '/api/v1/account'
const order = (id: number) => account + '/bookings/' + id
const admin = (branch: number) => '/api/v1/admin/branches/' + branch
const when = (date: string) => new Date(date).toLocaleString('en-GB', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Karachi',
}) + ' PKT'
const money = (value: number) => 'PKR ' + value.toFixed(2)
const error = (e: unknown) => e instanceof Error ? e.message : 'Request failed. Refresh and retry.'
function submit(action: (form: FormData) => void) {
  return (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    action(new FormData(event.currentTarget))
  }
}

function useDesk<T>(path: string, updated?: () => void) {
  const [data, setData] = useState<T>()
  const [busy, setBusy] = useState(false)
  const [status, setStatus] = useState('')
  const [version, setVersion] = useState(0)
  useEffect(() => {
    let active = true
    apiRequest<T>(path).then(result => { if (active) setData(result) })
      .catch(e => { if (active) setStatus(error(e)) })
    return () => { active = false }
  }, [path, version])
  function refresh() { setData(undefined); setVersion(v => v + 1) }
  const post: Post = async (url, body, message) => {
    if (busy) return
    setBusy(true); setStatus('Saving…')
    try {
      await apiRequest(url, { method: 'POST', body })
      setStatus(message); refresh(); updated?.()
    } catch (e) { setStatus(error(e)) }
    finally { setBusy(false) }
  }
  return { data, busy, post, refresh, info: <p className="desk-status" role="status">{status}</p> }
}

function MoveRequest({ id, post }: { id: number; post: Post }) {
  const [shows, setShows] = useState<Show[]>()
  const [status, setStatus] = useState('')
  return <details onToggle={event => {
    if (event.currentTarget.open) apiRequest<Show[]>(order(id) + '/destinations')
      .then(data => { setShows(data); setStatus(data.length ? '' : 'No matching screenings in another city.') })
      .catch(e => setStatus(error(e)))
  }}>
    <summary>Request a city transfer</summary>
    <p>{status}</p>
    {!!shows?.length && <form onSubmit={submit(f => post(order(id) + '/transfers',
      { show: Number(f.get('show')), reason: f.get('reason') }, 'Request sent to your original branch.'))}>
      <label>Destination<select required name="show" defaultValue="">
        <option value="">Choose a screening</option>
        {shows.map(s => <option key={s.screening_id} value={s.screening_id}>
          {s.city} · {s.branch} · {s.screen} · {when(s.starts_at)} · {money(s.price)} standard
        </option>)}
      </select></label>
      <label>Why do you need to move?<input required name="reason" maxLength={1000} /></label>
      <button>Request approval</button>
    </form>}
  </details>
}

function Selection({ move, post }: { move: Transfer; post: Post }) {
  const [seats, setSeats] = useState<{ seat_id: number; label: string; state: string; price: number }[]>([])
  const [picked, setPicked] = useState<number[]>([])
  const [status, setStatus] = useState('Loading seats…')
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000)
    apiRequest<typeof seats>('/api/v1/showtimes/' + move.destination_screening_id + '/seats')
      .then(data => { setSeats(data); setStatus(data.some(s => s.state === 'AVAILABLE') ? '' : 'No seats available.') })
      .catch(e => setStatus(error(e)))
    return () => clearInterval(timer)
  }, [move.destination_screening_id])
  const total = Number((seats.filter(s=>picked.includes(s.seat_id)).reduce((sum,s)=>sum+s.price,0)).toFixed(2))
  const diff = Number((total - move.total).toFixed(2))
  const left = Math.ceil((Date.parse(move.deadline) - now) / 1000)
  if (left <= 0) return <p>Approval expired. Your original booking is unchanged.</p>
  function finish(pay: boolean) {
    void post(account + '/transfers/' + move.transfer_id + '/complete',
      { seats: picked, total, pay }, 'Transfer complete. Open the replacement booking for new tickets.')
  }
  return <div>
    <p>{left}s remaining · Choose up to 12 seats. Availability is checked at confirmation.</p>
    <span role="status">{status}</span>
    <div className="move-seats">{seats.map(s => <button key={s.seat_id} type="button"
      aria-pressed={picked.includes(s.seat_id)} disabled={s.state !== 'AVAILABLE' || (picked.length >= 12 && !picked.includes(s.seat_id))}
      onClick={() => setPicked(picked.includes(s.seat_id) ? picked.filter(id => id !== s.seat_id) : [...picked, s.seat_id])}>
      {s.label}</button>)}</div>
    {!!picked.length && <>
      <p>Original {money(move.total)} · New {money(total)} · {diff > 0 ? 'Simulated charge ' + money(diff)
        : diff < 0 ? 'Automatic refund ' + money(-diff) : 'No price difference'}</p>
      <button onClick={() => finish(true)}>Confirm transfer{diff > 0 && ' and pay difference'}</button>
      {diff > 0 && <button onClick={() => finish(false)}>Simulate decline</button>}
    </>}
  </div>
}

function Moves({ moves, branch, post }: { moves: Transfer[]; branch?: number; post: Post }) {
  return moves.map(m => <div className="desk-item" key={m.transfer_id}>
    <strong>Transfer #{m.transfer_id} · Booking #{m.source_booking_id} · {m.status}</strong>
    <p>{m.title} · {m.city} · {m.branch} · {when(m.starts_at)}</p>
    <p>{m.request_reason}</p>
    {m.rejection_reason && <p>Reason given by branch staff — {m.rejection_reason}</p>}
    {m.destination_booking_id && <p>Replacement booking #{m.destination_booking_id}</p>}
    {branch && m.status === 'PENDING' && <form onSubmit={submit(f => post(admin(branch) + '/transfers/' + m.transfer_id,
      { approve: f.get('decision') === 'approve', reason: f.get('reason') }, 'Decision saved.'))}>
      <label>Decision<select required defaultValue="" name="decision"><option value="">Select</option>
        <option value="approve">Approve</option><option value="reject">Reject</option></select></label>
      <label>Reason (required for rejection)<input name="reason" maxLength={1000} /></label>
      <button>Save decision</button>
    </form>}
    {!branch && m.status === 'APPROVED' && <Selection move={m} post={post} />}
  </div>)
}

function Threads({ rows, branch, post }: { rows: Thread[]; branch?: number; post?: Post }) {
  const groups = new Map<number, Thread[]>()
  for (const row of rows) {
    const group = groups.get(row.support_id) ?? []
    group.push(row); groups.set(row.support_id, group)
  }
  if (!rows.length) return <p>No support requests.</p>
  return Array.from(groups, ([id, replies]) => {
    const first = replies[0]
    return <details key={id}>
      <summary>#{id} · {first.subject} · {first.status.replaceAll('_', ' ')}</summary>
      <p>{first.city} · {first.branch} {first.booking_id && ' · Booking #' + first.booking_id}</p>
      {replies.map(r => <div key={r.reply_id} className="desk-item">
        <small>{r.role === 'CUSTOMER' ? 'Customer' : 'Branch staff'} · {when(r.sent_at)}</small>
        <p>{r.message}</p></div>)}
      {post && first.status !== 'RESOLVED' && <form onSubmit={submit(f => post(
        (branch ? admin(branch) : account) + '/support/' + id + '/replies',
        { message: f.get('message'), status: f.get('status') }, 'Reply added to #' + id))}>
        <label>Reply<textarea name="message" required maxLength={4000} /></label>
        {branch && <label>Next status<select name="status"><option value="OPEN">Open</option>
          <option value="DETAILS_REQUESTED">Request details</option><option value="RESOLVED">Resolved</option></select></label>}
        <button>Send reply</button>
      </form>}
    </details>
  })
}

export function CustomerDesk({ updated, supportOnly = false }: { updated: () => void; supportOnly?: boolean }) {
  const { data, busy, post, refresh, info } = useDesk<Customer>(account + '/activity', updated)
  const [branch, setBranch] = useState(0)
  return <article className="panel panel-wide care">
    <div className="panel-heading"><h2>{supportOnly ? 'Branch support' : 'Bookings & support'}</h2><button disabled={busy} onClick={refresh}>Refresh</button></div>
    {info}
    {data && <fieldset disabled={busy}>
      {!supportOnly && <>
      <details><summary>Inbox · {data.notices.filter(n => !n.seen).length} unread</summary>
        {!data.notices.length && <p>No notifications yet.</p>}
        {data.notices.map(n => <div className="desk-item" key={n.notice_id}>
          <small>{when(n.created_at)}</small><p>{n.message}</p>
          {!n.seen && <button onClick={() => post(account + '/notices/' + n.notice_id + '/read', {}, 'Marked as read.')}>Mark read</button>}
        </div>)}
      </details>
      {data.terms.map(t => <details key={t.booking_id}>
        <summary>Booking #{t.booking_id} · {money(t.total)} · {t.status} · Transactions & options</summary>
        {data.ledger.filter(l => l.root === t.root).map((l,i) => <p key={i}>
          #{l.booking_id} · {l.kind.replaceAll('_',' ')} · {money(l.amount)} · {when(l.created_at)}</p>)}
        <strong>Net paid {money(data.ledger.filter(l => l.root === t.root)
          .reduce((sum,l) => sum + (l.kind.includes('REFUND') ? -l.amount : l.amount),0))}</strong>
        {t.can_cancel ? <details><summary>Cancel booking</summary>
          <p>Cancel all seats before {when(t.cancel_until)}. All tickets will be invalidated. Simulated refund {money(t.total)}.</p>
          <button onClick={() => post(order(t.booking_id) + '/cancel', { policy: t.policy_id }, 'Booking cancelled. Refund history updated.')}>Confirm cancellation</button>
        </details> : <p>Cancellation unavailable. {t.status === 'CONFIRMED' && t.cancel_until && 'Branch cutoff ' + when(t.cancel_until)}</p>}
        {t.can_transfer && <><p>Request a move before {when(t.transfer_until)}.</p><MoveRequest id={t.booking_id} post={post} /></>}
        {t.can_review && <form onSubmit={submit(f => post(order(t.booking_id) + '/reviews',
          { rating: Number(f.get('rating')), comment: f.get('comment') }, 'Review published.'))}>
          <label>Rate this movie<select required name="rating" defaultValue=""><option value="">Choose stars</option>
            {[5,4,3,2,1].map(n => <option key={n} value={n}>{'★'.repeat(n)}</option>)}</select></label>
          <label>Optional review<textarea name="comment" maxLength={2000} /></label><button>Publish review</button>
        </form>}
      </details>)}
      <Moves moves={data.transfers} post={post} />
      <details><summary>Help & frequently asked questions</summary>
        <h4>Where are my tickets?</h4><p>Open Booking history above and expand a confirmed booking for QR and PDF copies.</p>
        <h4>Can I change cities?</h4><p>Before the cutoff, cancel and rebook. Afterwards, request a transfer if the branch window is open. Approval lasts up to ten minutes. Only one successful move is allowed.</p>
        <h4>How are refunds paid?</h4><p>Eligible refunds are simulated automatically and appear in Transactions & options.</p>
      </details>
      </>}
      <details open={supportOnly}><summary>Contact branch support</summary>
        <form onSubmit={submit(f => post(account + '/support', { branch, booking: Number(f.get('booking')) || null,
          subject: f.get('subject'), message: f.get('message') }, 'Request opened. See your support threads below.'))}>
          <label>Branch<select required value={branch || ''} onChange={e => setBranch(Number(e.target.value))}>
            <option value="">Choose branch</option>{data.branches.map(b => <option key={b.branch_id} value={b.branch_id}>{b.city} · {b.name}</option>)}
          </select></label>
          <label>Related booking<select key={branch} name="booking"><option value="">No booking</option>
            {data.bookings.filter(b => b.branch_id === branch).map(b => <option key={b.booking_id} value={b.booking_id}>#{b.booking_id}</option>)}
          </select></label>
          <label>Subject<input required name="subject" maxLength={160} /></label>
          <label>Message<textarea required name="message" maxLength={4000} /></label><button>Open request</button>
        </form>
      </details>
      <Threads rows={data.threads} post={post} />
    </fieldset>}
  </article>
}

export function BranchDesk({ branch }: { branch: number }) {
  const { data, post, info, busy, refresh } = useDesk<Activity>(admin(branch) + '/activity')
  return <details className="care"><summary>Transfers & support</summary>
    <button disabled={busy} onClick={refresh}>Refresh requests</button>{info}
    {data && <fieldset disabled={busy}>
      <h3>City transfers</h3>{!data.transfers.length && <p>No transfer requests.</p>}
      <Moves moves={data.transfers} branch={branch} post={post} />
      <h3>Support threads</h3><Threads rows={data.threads} branch={branch} post={post} />
    </fieldset>}
  </details>
}

export function CancelShow({ branch, show, updated }: { branch: number; show: number; updated: () => void }) {
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  return <details className="care"><summary>Cancel screening</summary>
    <p>This cancels all bookings, invalidates tickets and issues simulated refunds. This cannot be undone.</p>
    <form onSubmit={submit(async f => {
      setBusy(true)
      try {
        await apiRequest(admin(branch) + '/shows/' + show + '/cancel', { method: 'POST', body: { reason: f.get('reason') } })
        updated()
      } catch (e) { setMessage(error(e)) }
      finally { setBusy(false) }
    })}>
      <label>Reason<input required name="reason" maxLength={1000} /></label>
      <button disabled={busy}>Confirm screening cancellation</button>
    </form><p role="status">{message}</p>
  </details>
}

export function MonitoringDesk() {
  const path = '/api/v1/admin/moderation'
  const { data, post, info, busy, refresh } = useDesk<Monitoring>(path)
  return <article className="panel panel-wide care">
    <div className="panel-heading"><h2>Review moderation & support</h2><button disabled={busy} onClick={refresh}>Refresh</button></div>
    {info}
    {data && <fieldset disabled={busy}>
      <details><summary>Movie reviews · {data.reviews.filter(r => r.reports).length} reported</summary>
        {data.reviews.map(r => <div className="desk-item" key={r.review_id}>
          <strong>#{r.review_id} · {r.title} · {r.rating}/5 · {r.hidden ? 'Hidden' : 'Public'}</strong>
          <p>{r.comment}</p>{r.reports && <p>Reports — {r.reports}</p>}
          <form onSubmit={submit(f => post(path + '/' + r.review_id,
            { hidden: f.get('action') === 'hide', reason: f.get('reason') }, 'Moderation decision recorded.'))}>
            <label>Action<select name="action" required defaultValue=""><option value="">Choose action</option>
              {!r.hidden && <option value="hide">Hide</option>}
              <option value="publish">{r.hidden ? 'Restore' : 'Keep visible'}</option></select></label>
            <label>Reason<input required name="reason" maxLength={1000} /></label><button>Record decision</button>
          </form>
        </div>)}
      </details>
      <details><summary>Decision history</summary>{data.history.map((h,i) => <p key={i}>
        {when(h.event_at)} · Admin #{h.actor_id} · {h.action} review #{h.target_id} · {h.reason}</p>)}</details>
      <details><summary>Support monitoring</summary><Threads rows={data.threads} /></details>
    </fieldset>}
  </article>
}

export function MovieReviews({ movie, customer }: { movie: number; customer: boolean }) {
  const { data, post, busy, info } = useDesk<Review[]>('/api/v1/movies/' + movie + '/reviews')
  return <div className="care"><h4>Audience reviews</h4>{info}
    {data && (data.length ? <fieldset disabled={busy}>
      <strong>{(data.reduce((sum,r) => sum+r.rating,0)/data.length).toFixed(1)} / 5 · {data.length} ratings</strong>
      {data.map(r => <div key={r.review_id} className="desk-item">
        <span aria-label={r.rating + ' out of 5'}>{'★'.repeat(r.rating)}</span><p>{r.comment}</p>
        {customer && <details><summary>Report review</summary>
          <form onSubmit={submit(f => post(account + '/reviews/' + r.review_id + '/reports',
            { reason: f.get('reason') }, 'Report sent to the moderation team.'))}>
            <label>Reason<input name="reason" required maxLength={1000} /></label><button>Report</button>
          </form></details>}
      </div>)}
    </fieldset> : <p>No ratings yet.</p>)}
  </div>
}
