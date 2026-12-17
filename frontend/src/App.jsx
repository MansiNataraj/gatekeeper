import { useCallback, useState } from 'react'
import { clearToken, getToken } from './api.js'
import Login from './components/Login.jsx'
import LiveStats from './components/LiveStats.jsx'
import Keys from './components/Keys.jsx'
import Routes from './components/Routes.jsx'

const TABS = [
  { id: 'live', label: 'Live traffic' },
  { id: 'keys', label: 'API keys' },
  { id: 'routes', label: 'Routes & limits' },
]

export default function App() {
  const [authed, setAuthed] = useState(Boolean(getToken()))
  const [tab, setTab] = useState('live')

  const logout = useCallback(() => {
    clearToken()
    setAuthed(false)
  }, [])

  if (!authed) return <Login onLoggedIn={() => setAuthed(true)} />

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true" />
          Gatekeeper
        </div>
        <nav className="tabs" aria-label="Sections">
          {TABS.map((t) => (
            <button key={t.id} className={t.id === tab ? 'tab active' : 'tab'} onClick={() => setTab(t.id)}>
              {t.label}
            </button>
          ))}
        </nav>
        <button className="ghost" onClick={logout}>Sign out</button>
      </header>
      <main>
        {tab === 'live' && <LiveStats onUnauthorized={logout} />}
        {tab === 'keys' && <Keys onUnauthorized={logout} />}
        {tab === 'routes' && <Routes onUnauthorized={logout} />}
      </main>
    </div>
  )
}
