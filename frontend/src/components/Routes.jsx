import { useState } from 'react'
import { fetchRoutes, resetLimits, saveLimits } from '../api.js'
import usePolling from './usePolling.js'

const EMPTY = { algorithm: 'TOKEN_BUCKET', limit: 100, windowSeconds: 60, burst: '' }

export default function Routes({ onUnauthorized }) {
  const { data: routes, error, reload } = usePolling(fetchRoutes, 5000, onUnauthorized)

  if (!routes) return <p className="muted">{error || 'Loading…'}</p>

  return (
    <div className="stack">
      <p className="muted">
        Limits saved here replace the configured defaults on every gateway instance within a couple of seconds.
        Reset to go back to the defaults.
      </p>
      {routes.map((route) => (
        <RouteCard key={route.id} route={route} onChanged={reload} />
      ))}
    </div>
  )
}

function RouteCard({ route, onChanged }) {
  const [message, setMessage] = useState('')
  const overridden = Boolean(route.override && (route.override.key || route.override.user))

  async function save(scope, spec) {
    // The server replaces the whole override, so carry over whatever was already overridden.
    const next = {
      key: route.override?.key ?? undefined,
      user: route.override?.user ?? undefined,
      [scope]: spec,
    }
    try {
      await saveLimits(route.id, next)
      setMessage(`Saved ${scope} limit.`)
      await onChanged()
    } catch (e) {
      setMessage(e.message)
    }
  }

  async function reset() {
    try {
      await resetLimits(route.id)
      setMessage('Back to configured defaults.')
      await onChanged()
    } catch (e) {
      setMessage(e.message)
    }
  }

  return (
    <section className="card">
      <div className="route-head">
        <div>
          <h2>
            {route.id} {overridden && <span className="badge warn">overridden</span>}
          </h2>
          <div className="muted mono small">
            {route.pathPrefix} → {route.upstream}
          </div>
        </div>
        <div className="muted small">
          If Redis is down: {route.failureMode === 'FAIL_OPEN' ? 'fail open' : 'fail closed'}
        </div>
      </div>
      <div className="limits">
        <LimitEditor title="Per API key" spec={route.effectiveKeyLimit} onSave={(s) => save('key', s)} />
        <LimitEditor title="Per user" spec={route.effectiveUserLimit} onSave={(s) => save('user', s)} />
      </div>
      <div className="route-foot">
        <button className="ghost" onClick={reset} disabled={!overridden}>Reset to defaults</button>
        {message && <span className="muted small">{message}</span>}
      </div>
    </section>
  )
}

function LimitEditor({ title, spec, onSave }) {
  const [draft, setDraft] = useState(() => toDraft(spec))
  const set = (field) => (e) => setDraft({ ...draft, [field]: e.target.value })

  return (
    <form
      className="limit"
      onSubmit={(e) => {
        e.preventDefault()
        onSave({
          algorithm: draft.algorithm,
          limit: Number(draft.limit),
          windowSeconds: Number(draft.windowSeconds),
          burst: draft.algorithm === 'TOKEN_BUCKET' && draft.burst !== '' ? Number(draft.burst) : null,
        })
      }}
    >
      <h3>{title}</h3>
      {!spec && <p className="muted small">No limit configured. Fill this in to add one.</p>}
      <label>
        Algorithm
        <select value={draft.algorithm} onChange={set('algorithm')}>
          <option value="TOKEN_BUCKET">Token bucket</option>
          <option value="SLIDING_WINDOW">Sliding window</option>
        </select>
      </label>
      <div className="inline">
        <label>
          Requests
          <input type="number" min="1" value={draft.limit} onChange={set('limit')} />
        </label>
        <label>
          per seconds
          <input type="number" min="1" value={draft.windowSeconds} onChange={set('windowSeconds')} />
        </label>
        {draft.algorithm === 'TOKEN_BUCKET' && (
          <label>
            Burst
            <input type="number" min="1" placeholder="= requests" value={draft.burst} onChange={set('burst')} />
          </label>
        )}
      </div>
      <button className="primary">Save</button>
    </form>
  )
}

function toDraft(spec) {
  if (!spec) return { ...EMPTY }
  return {
    algorithm: spec.algorithm,
    limit: spec.limit,
    windowSeconds: spec.windowSeconds,
    burst: spec.burst ?? '',
  }
}
