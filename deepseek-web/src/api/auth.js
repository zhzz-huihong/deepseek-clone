import { apiFetch, setToken, clearToken } from './http'

async function readResult(response) {
  let data = {}
  try {
    data = await response.json()
  } catch {
    data = {}
  }

  if (!response.ok) {
    const err = new Error(data.message || `请求失败：${response.status}`)
    err.status = response.status
    err.captchaRequired = Boolean(data.captchaRequired)
    const retryAfter =
      Number(data.retryAfterSeconds) ||
      Number(response.headers.get('Retry-After')) ||
      0
    if (retryAfter > 0) {
      err.retryAfterSeconds = retryAfter
    }
    throw err
  }

  return data
}

export async function getSlideCaptcha() {
  const response = await apiFetch('/api/auth/captcha/slide', {
    method: 'GET',
  })
  return readResult(response)
}

export async function verifySlideCaptcha({ captchaId, x, durationMs, track }) {
  const response = await apiFetch('/api/auth/captcha/verify', {
    method: 'POST',
    body: JSON.stringify({ captchaId, x, durationMs, track }),
  })
  return readResult(response)
}

export async function login(username, password, captchaToken = null) {
  const payload = { username, password }
  if (captchaToken) {
    payload.captchaToken = captchaToken
  }
  const response = await apiFetch('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify(payload)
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
