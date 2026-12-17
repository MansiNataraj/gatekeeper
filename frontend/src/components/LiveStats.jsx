import { fetchStats } from '../api.js'
import usePolling from './usePolling.js'
import TrafficChart from './TrafficChart.jsx'

const fmt = (n) => new Intl.NumberFormat().format(n)

export default function LiveStats({ onUnauthorized }) {
  const { data, error } = usePolling(fetchStats, 1000, onUnauthorized)

  if (!data) {
    return <p className="muted">{error ? `Could not load stats: ${error}` : 'Loading…'}</p>
  }

  // The newest second is still filling up, so rates use the five seconds before it.
  const settled = data.series.slice(0, -1)
  const recent = settled.slice(-5)
  const rate = (field) => recent.reduce((sum, p) => sum + p[field], 0) / Math.max(recent.length, 1)
  const allowedPerSec = rate('allowed')
  const blockedPerSec = rate('blocked')
  const total = data.allowedLastMinute + data.blockedLastMinute
  const blockShare = total === 0 ? 0 : (data.blockedLastMinute / total) * 100
  const maxRequests = Math.max(1, ...data.topConsumers.map((c) => c.requests))

  return (
    <div className="stack">
      {error && <p className="error">Connection problem: {error}</p>}

      <section className="tiles">
        <Tile label="Requests / sec" value={allowedPerSec.toFixed(1)} hint="allowed, last 5s average" />
        <Tile label="Blocked / sec" value={blockedPerSec.toFixed(1)} hint="429 responses, last 5s average" tone="warn" />
        <Tile label="Blocked share" value={`${blockShare.toFixed(1)}%`} hint="of the last minute" />
        <Tile
          label="Last minute"
          value={fmt(total)}
          hint={`${fmt(data.allowedLastMinute)} allowed · ${fmt(data.blockedLastMinute)} blocked`}
        />
      </section>

      <section className="card">
        <h2>Requests per second, last 60 seconds</h2>
        <TrafficChart series={data.series} />
        <div className="legend">
          <span><i className="dot allowed" /> allowed</span>
          <span><i className="dot blocked" /> blocked</span>
        </div>
      </section>

      <section className="card">
        <h2>Top consumers</h2>
        {data.topConsumers.length === 0 ? (
          <p className="muted">No traffic recorded yet. Send a request through the gateway with an API key.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>API key</th>
                <th>User</th>
                <th className="num">Requests</th>
                <th className="num">Blocked</th>
                <th aria-label="Share" />
              </tr>
            </thead>
            <tbody>
              {data.topConsumers.map((c) => (
                <tr key={c.keyId}>
                  <td>
                    {c.name} <span className="muted mono">{c.keyId}</span>
                  </td>
                  <td>{c.userId}</td>
                  <td className="num">{fmt(c.requests)}</td>
                  <td className="num">{fmt(c.blocked)}</td>
                  <td className="bar-cell">
                    <div className="bar">
                      <div className="bar-fill" style={{ width: `${(c.requests / maxRequests) * 100}%` }} />
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        <p className="muted small">Totals since recording started, shared across all gateway instances.</p>
      </section>
    </div>
  )
}

function Tile({ label, value, hint, tone }) {
  return (
    <div className={tone === 'warn' ? 'card tile warn' : 'card tile'}>
      <div className="tile-label">{label}</div>
      <div className="tile-value">{value}</div>
      <div className="muted small">{hint}</div>
    </div>
  )
}
