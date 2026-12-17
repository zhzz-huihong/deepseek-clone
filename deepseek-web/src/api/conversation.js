import { apiFetch } from './http'
const BASE_URL = '/api';

async function request(url, options = {}) {
  const response = await apiFetch(`${BASE_URL}${url}`, options);

  if (!response.ok) {
    throw new Error(`HTTP ${response.status}`);
  }

  if (response.status === 204) {
    return null;
  }

  return response.json();
}

export function getConversations() {
  return request('/conversations');
}

export function createConversation(title = '新对话') {
  return request('/conversations', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ title })
  });
}

export function getMessages(conversationId) {
  return request(`/conversations/${conversationId}/messages`);
}

export function renameConversation(id, title) {
  return request(`/conversations/${id}`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ title })
  });
}

export function deleteConversation(id) {
  return request(`/conversations/${id}`, {
    method: 'DELETE'
  });
}

export function pinConversation(id, pinned) {
  return request(`/conversations/${id}/pin`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ pinned })
  });
}