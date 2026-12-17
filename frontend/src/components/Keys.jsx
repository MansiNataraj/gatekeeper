import { useState } from 'react'
import { createKey, fetchKeys, revokeKey } from '../api.js'
import usePolling from './usePolling.js'

export default function Keys({ onUnauthorized }) {
  const { data: keys, error, reload } = usePolling(fetchKeys, 5000, onUnauthorized)
  const [name, setName] = useState('')
  const [userId, setUserId] = useState('')
  const [created, setCreated] = useState(null)
  const [formError, setFormError] = useState('')
  const [copied, setCopied] = useState(false)

  async function submit(event) {
    event.preventDefault()
    setFormError('')
    try {
      const result = await createKey(name, userId)
      setCreated(result)
      setCopied(false)
      setName('')
      await reload()
    } catch (e) {
      setFormError(e.message)
    }
  }

  async function revoke(key) {
    if (!window.confirm(`Revoke "${key.name}"? Clients using it will get 401.`)) return
    try {
      await revokeKey(key.id)
      await reload()
    } catch (e) {
      setFormError(e.message)
    }
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(created.key)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }

  return (
    <div className="stack">
      <form className="card form-row" onSubmit={submit}>
        <h2>Create an API key</h2>
        <label>
          Name
          <input value={name} onChange={(e) => setName(e.target.value)} placeholder="mobile app" required />
        </label>
        <label>
          User
          <input value={userId} onChange={(e) => setUserId(e.target.value)} placeholder="user-42" required />
        </label>
        <button className="primary" disabled={!name.trim() || !userId.trim()}>Create key</button>
        {formError && <p className="error">{formError}</p>}
        <p className="muted small">Keys that share a user also share that user&apos;s per-user limit.</p>
      </form>

      {created && (
        <div className="card notice">
          <strong>Copy this key now.</strong> It is shown once and only its hash is stored.
          <div className="secret">
            <code>{created.key}</code>
            <button onClick={copy}>{copied ? 'Copied' : 'Copy'}</button>
          </div>
          <button className="ghost" onClick={() => setCreated(null)}>Dismiss</button>
        </div>
      )}

      <section className="card">
        <h2>Keys</h2>
        {error && <p className="error">{error}</p>}
        {!keys ? (
          <p className="muted">Loading…</p>
        ) : keys.length === 0 ? (
          <p className="muted">No keys yet.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Name</th>
                <th>ID</th>
                <th>User</th>
                <th>Created</th>
                <th>Status</th>
                <th aria-label="Actions" />
              </tr>
            </thead>
            <tbody>
              {keys.map((k) => (
                <tr key={k.id}>
                  <td>{k.name}</td>
                  <td className="mono">{k.id}</td>
                  <td>{k.userId}</td>
                  <td>{new Date(k.createdAtMs).toLocaleString()}</td>
                  <td>
                    <span className={k.revoked ? 'badge off' : 'badge on'}>{k.revoked ? 'revoked' : 'active'}</span>
                  </td>
                  <td className="num">
                    {!k.revoked && <button className="danger" onClick={() => revoke(k)}>Revoke</button>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
    </div>
  )
}
