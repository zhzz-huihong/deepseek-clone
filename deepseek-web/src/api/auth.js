import { apiFetch, setToken, clearToken } from './http'

async function readResult(response) {
  const data = await response.json()

  if (!response.ok) {
    throw new Error(data.message || `请求失败：${response.status}`)
  }

  return data
}

export async function login(username, password) {
  const response = await apiFetch('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify({ username, password })
  })

  const data = await readResult(response)
  setToken(data.accessToken)
  return data
}

export async function register(username, password) {
  const response = await apiFetch('/api/auth/register', {
    method: 'POST',
    body: JSON.stringify({ username, password })
  })

  return readResult(response)
}

export function logout() {
  clearToken()
}