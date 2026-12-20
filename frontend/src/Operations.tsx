import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { apiRequest } from './api'
import './Operations.css'

type Role = 'BRANCH_ADMIN' | 'SUPER_ADMIN'
type BranchMetric = {
  branch_id: number; name: string; city: string; status: string
  confirmed_bookings: number; successful_payment_total?: number; successful_sales?: number
  inventory_seats: number; occupied_seats: number
}
type BackupRecord = {
  backup_id: number; job_type: string; created_at: string; result: string
  verified_at?: string; sha256?: string; size_bytes?: number; failure_reason?: string
}
type Health = {
  lastAttempt: BackupRecord | null
  lastSuccessful: BackupRecord | null
  lastRestoreTest: { test_id: number; backup_id: number; tested_at: string; result: string; notes: string; duration_ms: number } | null
}
type Series = { label:string; count:number }[]
function Metrics({title, rows}: {title:string; rows:Series}) {
  return <section><h3>{title}</h3>{rows.length ? rows.map((r,i)=>
    <div className="metric" key={i}><span>{r.label}</span><meter value={r.count} max={Math.max(1,...rows.map(x=>x.count))}/><b>{r.count}</b></div>
  ) : <p>No bookings yet.</p>}</section>
}
type Dashboard = {
  movies: Series; trend: Series
  totals: Record<string, number>
  branches: BranchMetric[]
  service: { maintenance: { enabled: boolean; message: string; updated_at: string } }
  backup: Health
}
type Audit = { entry_id: number; actor_id: number | null; actor_email: string | null
  action: string; target_type: string; target_id: string; outcome: string; reason: string; event_at: string }
type BranchReport = {
  branch: BranchMetric; movies: Series; summary: Record<string,number>
  orders: {booking_id:number; title:string; total:number; status:string}[]
  scans: {scan_id:number; scanned_at:string; result:string}[]
  activity: {action:string; event_at:string}[]
}

const date = (value?: string) => value ? new Date(value).toLocaleString('en-PK',{timeZone:'Asia/Karachi'}) : 'Not recorded'
const money = (value?: number) => 'PKR ' + Number(value ?? 0).toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const error = (e: unknown) => e instanceof Error ? e.message : 'Request failed. Please try again.'

export function OperationsDesk({ role }: { role: Role }) {
  const [status, setStatus] = useState('')
  const [dashboard, setDashboard] = useState<Dashboard>()
  const [audit, setAudit] = useState<Audit[]>([])
  const [report, setReport] = useState<BranchReport>()
  const branchReport = report?.branch
  const [assigned, setAssigned] = useState<{branch_id:number;name:string}[]>([])
  useEffect(()=>{
    if(role === 'BRANCH_ADMIN') apiRequest<{branches:typeof assigned}>('/api/v1/admin/cinema')
      .then(data=>setAssigned(data.branches)).catch(e=>setStatus(error(e)))
  },[role])
  const [branchId, setBranchId] = useState('')
  const [message, setMessage] = useState('BookTix is temporarily under maintenance.')
  const [busy, setBusy] = useState(false)

  const refresh = useCallback((signal?: AbortSignal) => {
    if (role !== 'SUPER_ADMIN') return
    return Promise.all([
      apiRequest<Dashboard>('/api/v1/admin/operations/dashboard'),
      apiRequest<Audit[]>('/api/v1/admin/operations/audit?limit=100'),
    ]).then(([data, events]) => {
      if (signal?.aborted) return
      setDashboard(data)
      setAudit(events)
      setMessage(data.service.maintenance.message)
    }).catch(e => { if (!signal?.aborted) setStatus(error(e)) })
  }, [role])

  useEffect(() => {
    const controller = new AbortController()
    void refresh(controller.signal)
    return () => controller.abort()
  }, [refresh])

  async function loadBranch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true); setStatus('')
    try {
      const data = await apiRequest<BranchReport>('/api/v1/admin/operations/branches/' + encodeURIComponent(branchId) + '/reports')
      setReport(data)
    } catch (e) { setStatus(error(e)) }
    finally { setBusy(false) }
  }

  async function action(path: string, body?: object, success?: string) {
    setBusy(true); setStatus('')
    try {
      const result = await apiRequest<{ backupId?: number; testId?: number }>(path, {
        method: 'POST', ...(body ? { body } : {}),
      })
      setStatus(success ? success + (result.backupId ? ' #' + result.backupId : result.testId ? ' #' + result.testId : '') : 'Operation completed.')
      await refresh()
    } catch (e) { setStatus(error(e)) }
    finally { setBusy(false) }
  }

  async function maintenance(enabled: boolean) {
    await action('/api/v1/admin/operations/maintenance', { enabled, message }, enabled ? 'Maintenance enabled.' : 'Maintenance disabled.')
  }

  const branches = dashboard?.branches ?? []
  return <article className="panel panel-wide operations">
    <div className="panel-heading">
      <div><p className="eyebrow">CINEMA MANAGEMENT</p><h2>Operations & service health</h2></div>
      <button type="button" className="button button-quiet" onClick={() => void refresh()} disabled={busy}>Refresh</button>
    </div>
    <p className="desk-status" role="status">{status}</p>

    {role === 'SUPER_ADMIN' && dashboard && <>
      <div className="operations-stats">
        {Object.entries(dashboard.totals).map(([key, value]) => <div className="operations-stat" key={key}>
          <strong>{Number(value).toLocaleString()}</strong><span>{key.replaceAll('_', ' ')}</span>
        </div>)}
      </div>
      <Metrics title="Most booked films" rows={dashboard.movies}/>
      <Metrics title="Bookings by day · last 30 days" rows={dashboard.trend}/>
      <section>
        <h3>Branch performance</h3>
        <div className="operations-table-wrap"><table className="operations-table">
          <thead><tr><th>Branch</th><th>Status</th><th>Confirmed</th><th>Sales</th><th>Occupancy</th></tr></thead>
          <tbody>{branches.map(branch => <tr key={branch.branch_id}>
            <td>{branch.name}<small>{branch.city}</small></td><td>{branch.status}</td>
            <td>{branch.confirmed_bookings}</td>
            <td>{money(branch.successful_payment_total)}</td>
            <td>{branch.occupied_seats} / {branch.inventory_seats}</td>
          </tr>)}</tbody>
        </table></div>
      </section>
      <section>
        <h3>System-wide maintenance</h3>
        <p>{dashboard.service.maintenance.enabled ? 'Maintenance is ON' : 'Normal service is ON'}</p>
        <label>Message shown to affected users<input value={message} onChange={e => setMessage(e.target.value)} maxLength={500} /></label>
        <div className="button-row">
          <button type="button" className="button button-secondary" disabled={busy || dashboard.service.maintenance.enabled} onClick={() => void maintenance(true)}>Enable maintenance</button>
          <button type="button" className="button button-primary" disabled={busy || !dashboard.service.maintenance.enabled} onClick={() => void maintenance(false)}>Restore normal service</button>
        </div>
        <small>Last changed: {date(dashboard.service.maintenance.updated_at)}</small>
      </section>
      <section>
        <h3>Backup & recovery</h3>
        <p>Latest attempt: {dashboard.backup.lastAttempt?.result ?? 'No backup recorded'} · {date(dashboard.backup.lastAttempt?.created_at)}</p>
        <p>Last verified backup: {dashboard.backup.lastSuccessful?.result ?? 'None'} · {date(dashboard.backup.lastSuccessful?.verified_at)}</p>
        <p>Latest isolated restore: {dashboard.backup.lastRestoreTest?.result ?? 'Not tested'} · {date(dashboard.backup.lastRestoreTest?.tested_at)}</p>
        {dashboard.backup.lastAttempt?.failure_reason && <p role="alert">{dashboard.backup.lastAttempt.failure_reason}</p>}
        <div className="button-row">
          <button type="button" className="button button-secondary" disabled={busy} onClick={() => void action('/api/v1/admin/operations/backups/run', undefined, 'Backup completed')}>Run backup</button>
          <button type="button" className="button button-secondary" disabled={busy} onClick={() => void action('/api/v1/admin/operations/backups/pre-migration', undefined, 'Pre-migration backup completed')}>Pre-migration backup</button>
          <button type="button" className="button button-secondary" disabled={busy} onClick={() => void action('/api/v1/admin/operations/backups/restore-tests', undefined, 'Restore test recorded')}>Run isolated restore test</button>
        </div>
        <small>Backup storage is encrypted. Configure the backup encryption key and PostgreSQL client tools on the server.</small>
      </section>
      <section>
        <h3>Recent audit history</h3>
        {audit.length ? audit.slice(0, 30).map(event => <div className="operations-audit" key={event.entry_id}>
          <strong>{event.action} · {event.outcome}</strong>
          <span>{event.actor_email ?? 'System'} · {event.target_type} {event.target_id} · {date(event.event_at)}</span>
          {event.reason && <p>{event.reason}</p>}
        </div>) : <p>No audit events recorded.</p>}
      </section>
    </>}

    {role === 'BRANCH_ADMIN' && <section>
      <h3>Assigned branch report</h3>
      <form className="operations-branch-form" onSubmit={loadBranch}>
        <label>Branch<select value={branchId} onChange={e=>{setBranchId(e.target.value);setReport(undefined)}} required>
          <option value="">Choose assigned branch</option>{assigned.map(b=><option key={b.branch_id} value={b.branch_id}>{b.name}</option>)}</select></label>
        <button type="submit" className="button button-secondary" disabled={busy}>Load report</button>
      </form>
      {report && <>
        <div className="operations-stats">{Object.entries(report.summary).map(([key,n])=>
          <div className="operations-stat" key={key}><strong>{n.toLocaleString()}</strong><span>{key.replaceAll('_',' ')}</span></div>)}</div>
        <Metrics title="Film performance" rows={report.movies}/>
        <details><summary>Recent bookings ({report.orders.length})</summary>{report.orders.map(o=>
          <p key={o.booking_id}>#{o.booking_id} · {o.title} · {money(o.total)} · {o.status}</p>)}</details>
        <details><summary>Admission scans ({report.scans.length})</summary>{report.scans.map(s=>
          <p key={s.scan_id}>{date(s.scanned_at)} · {s.result}</p>)}</details>
        <details><summary>Branch activity ({report.activity.length})</summary>{report.activity.map((a,i)=>
          <p key={i}>{date(a.event_at)} · {a.action}</p>)}</details>
      </>}
      {branchReport && <div className="operations-stats">
        <div className="operations-stat"><strong>{branchReport.confirmed_bookings}</strong><span>Confirmed bookings</span></div>
        <div className="operations-stat"><strong>{money(branchReport.successful_sales)}</strong><span>Successful sales</span></div>
        <div className="operations-stat"><strong>{branchReport.occupied_seats} / {branchReport.inventory_seats}</strong><span>Occupied seats</span></div>
      </div>}
    </section>}
  </article>
}

export function ServiceNotice() {
  const [notice, setNotice] = useState<{ enabled: boolean; message: string }>()
  useEffect(() => {
    let active = true
    apiRequest<{ maintenance: { enabled: boolean; message: string } }>('/api/v1/service-status')
      .then(data => { if (active) setNotice(data.maintenance) })
      .catch(() => { if (active) setNotice(undefined) })
    return () => { active = false }
  }, [])
  if (!notice?.enabled) return null
  return <div className="service-notice" role="status">
    <strong>Scheduled maintenance</strong><span>{notice.message}</span>
  </div>
}
