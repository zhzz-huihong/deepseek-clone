import { apiFetch } from './http'

async function parseError(response, fallback) {
  let message = fallback
  try {
    const text = await response.text()
    if (text) {
      try {
        const json = JSON.parse(text)
        message = json.message || json.detail || json.error || fallback
      } catch {
        message = text
      }
    }
  } catch {
    // ignore
  }
  const err = new Error(message)
  err.status = response.status
  return err
}

export async function listKnowledgeDocuments() {
  const response = await apiFetch('/api/knowledge/documents')
  if (!response.ok) {
    throw await parseError(response, `获取知识库文档失败：HTTP ${response.status}`)
  }
  return response.json()
}

export async function uploadKnowledgeDocument(file) {
  const formData = new FormData()
  formData.append('file', file)

  const response = await apiFetch('/api/knowledge/documents/upload', {
    method: 'POST',
    body: formData,
  })
  if (!response.ok) {
    throw await parseError(response, `上传文档失败：HTTP ${response.status}`)
  }
  return response.json()
}

export async function processKnowledgeDocument(id) {
  const response = await apiFetch(`/api/knowledge/documents/${id}/process`, {
    method: 'POST',
  })
  if (!response.ok) {
    throw await parseError(response, `文档解析分块失败：HTTP ${response.status}`)
  }
  return response.json()
}

export async function getKnowledgeDocumentChunks(id) {
  const response = await apiFetch(`/api/knowledge/documents/${id}/chunks`)
  if (!response.ok) {
    throw await parseError(response, `获取文档分块失败：HTTP ${response.status}`)
  }
  return response.json()
}

export async function indexKnowledgeDocument(id) {
  const response = await apiFetch(`/api/knowledge/documents/${id}/index`, {
    method: 'POST',
  })
  if (!response.ok) {
    throw await parseError(response, `建立向量索引失败：HTTP ${response.status}`)
  }
  return response.json()
}

export async function deleteKnowledgeDocument(id) {
  const response = await apiFetch(`/api/knowledge/documents/${id}`, {
    method: 'DELETE',
  })
  if (!response.ok && response.status !== 202 && response.status !== 204) {
    throw await parseError(response, `删除文档失败：HTTP ${response.status}`)
  }
  if (response.status === 204) return null
  try {
    return await response.json()
  } catch {
    return null
  }
}
