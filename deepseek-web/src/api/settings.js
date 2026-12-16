import { apiFetch } from './http'

async function parseError(response, fallback) {
  try {
    const text = await response.text()
    if (!text) return fallback
    try {
      const json = JSON.parse(text)
      return json.message || json.detail || json.error || fallback
    } catch {
      return text
    }
  } catch {
    return fallback
  }
}

export async function getAllLlmConfigs() {
  const response = await apiFetch('/api/settings/llm/all')
  if (!response.ok) {
    throw new Error(await parseError(response, `获取 API 设置失败：HTTP ${response.status}`))
  }
  return response.json()
}

export async function getLlmConfig(provider = 'deepseek') {
  const response = await apiFetch(`/api/settings/llm?provider=${encodeURIComponent(provider)}`)
  if (!response.ok) {
    throw new Error(await parseError(response, `获取 API 设置失败：HTTP ${response.status}`))
  }
  return response.json()
}

export async function saveLlmConfig(apiKey, provider = 'deepseek') {
  const response = await apiFetch(`/api/settings/llm?provider=${encodeURIComponent(provider)}`, {
    method: 'PUT',
    body: JSON.stringify({ apiKey }),
  })
  if (!response.ok) {
    throw new Error(await parseError(response, `保存 API Key 失败：HTTP ${response.status}`))
  }
  return response.json()
}

export async function deleteLlmConfig(provider = 'deepseek') {
  const response = await apiFetch(`/api/settings/llm?provider=${encodeURIComponent(provider)}`, {
    method: 'DELETE',
  })
  if (!response.ok && response.status !== 204) {
    throw new Error(await parseError(response, `清除 API Key 失败：HTTP ${response.status}`))
  }
}

export async function testLlmConfig(apiKey, provider = 'deepseek') {
  const payload = apiKey && apiKey.trim() ? { apiKey: apiKey.trim() } : {}
  const response = await apiFetch(`/api/settings/llm/test?provider=${encodeURIComponent(provider)}`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
  if (!response.ok) {
    throw new Error(await parseError(response, `连接测试失败：HTTP ${response.status}`))
  }
  return response.json()
}
