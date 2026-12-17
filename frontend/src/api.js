// Thin wrapper around the gateway's admin API. The token lives in sessionStorage only.
const TOKEN_KEY = 'gatekeeper.token'

export const getToken = () => sessionStorage.getItem(TOKEN_KEY)
export const clearToken = () => sessionStorage.removeItem(TOKEN_KEY)

export class ApiError extends Error {
  constructor(status, message) {
    super(message)
    this.status = status
  }
}

async function request(path, { method = 'GET', body } = {}) {
  const headers = {}
  const token = getToken()
  if (token) headers.Authorization = `Bearer ${token}`
  if (body !== undefined) headers['Content-Type'] = 'application/json'

  const response = await fetch(path, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  })

  if (response.status === 204) return null
  const text = await response.text()
  const data = text ? JSON.parse(text) : null
  if (!response.ok) {
    throw new ApiError(response.status, data?.message || `Request failed (${response.status})`)
  }
  return data
}

export async function login(username, password) {
  const data = await request('/admin/login', { method: 'POST', body: { username, password } })
  sessionStorage.setItem(TOKEN_KEY, data.token)
}

export const fetchStats = () => request('/admin/stats')
export const fetchKeys = () => request('/admin/keys')
export const createKey = (name, userId) => request('/admin/keys', { method: 'POST', body: { name, userId } })
export const revokeKey = (id) => request(`/admin/keys/${id}`, { method: 'DELETE' })
export const fetchRoutes = () => request('/admin/routes')
export const saveLimits = (routeId, override) =>
  request(`/admin/routes/${routeId}/limits`, { method: 'PUT', body: override })
export const resetLimits = (routeId) => request(`/admin/routes/${routeId}/limits`, { method: 'DELETE' })
