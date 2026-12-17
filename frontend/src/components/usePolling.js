import { useEffect, useRef, useState } from 'react'
import { ApiError } from '../api.js'

/** Calls `load` now and then every `intervalMs`. Signs the user out if the token stops working. */
export default function usePolling(load, intervalMs, onUnauthorized) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const loadRef = useRef(load)
  loadRef.current = load

  useEffect(() => {
    let stopped = false
    async function tick() {
      try {
        const next = await loadRef.current()
        if (!stopped) {
          setData(next)
          setError('')
        }
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) {
          onUnauthorized()
        } else if (!stopped) {
          setError(e.message)
        }
      }
    }
    tick()
    const timer = setInterval(tick, intervalMs)
    return () => {
      stopped = true
      clearInterval(timer)
    }
  }, [intervalMs, onUnauthorized])

  return { data, error, reload: () => loadRef.current().then(setData) }
}
