<script setup>
import { ref, reactive, onMounted, onBeforeUnmount, nextTick } from "vue";
import ConversationSidebar from "./components/ConversationSidebar.vue";
import AuthView from "./components/AuthView.vue";
import { getToken, clearToken, apiFetch } from "./api/http";
import {
  getConversations,
  createConversation,
  getMessages,
  deleteConversation,
  renameConversation,
} from "./api/conversation.js";

const conversations = ref([]);
const activeConversationId = ref(null);
const messages = ref([]);
const question = ref("");
const ragEnabled = ref(false);
const ragTopK = ref(5);
const loading = ref(false);
const errorMessage = ref("");
const messagesElement = ref(null);

const authenticated = ref(Boolean(getToken()));
const currentUsername = ref("");
let abortController = null;
let selectionVersion = 0;
let sendingVersion = 0;
let authVersion = 0
let conversationLoadVersion = 0

function scrollToBottom() {
  nextTick(() => {
    if (messagesElement.value) {
      messagesElement.value.scrollTop = messagesElement.value.scrollHeight;
    }
  });
}

function stopGeneration() {
  const last = messages.value[messages.value.length - 1]

  if (
    loading.value &&
    last?.role === 'assistant' &&
    last.status === 'STREAMING'
  ) {
    last.status = 'CANCELLED'
  }

  ++sendingVersion

  if (abortController) {
    abortController.abort()
    abortController = null
  }

  loading.value = false
}

async function loadConversations() {
  const version = ++conversationLoadVersion
  const currentAuthVersion = authVersion

  const result = await getConversations()

  if (
    version !== conversationLoadVersion ||
    currentAuthVersion !== authVersion ||
    !authenticated.value
  ) {
    return
  }

  conversations.value = result
}

async function selectConversation(id) {
  if (loading.value) stopGeneration();
  const version = ++selectionVersion;
  activeConversationId.value = id;
  messages.value = [];
  errorMessage.value = "";
  localStorage.setItem("activeConversationId", String(id));
  try {
    const history = await getMessages(id);
    if (version !== selectionVersion || activeConversationId.value !== id)
      return;
    messages.value = history.map((item) => ({
      id: item.id,
      role: item.role,
      content: item.content ?? "",
      status: item.status,
    }));
    scrollToBottom();
  } catch (error) {
    if (version === selectionVersion)
      errorMessage.value = `加载历史消息失败：${error.message}`;
  }
}

async function newConversation() {
  stopGeneration()

  // stopGeneration 已经递增 sendingVersion
  const version = sendingVersion
  const currentAuthVersion = authVersion

  try {
    const conversation = await createConversation()

    if (
      version !== sendingVersion ||
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }

    await loadConversations()

    if (
      version !== sendingVersion ||
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }

    await selectConversation(conversation.id)
  } catch (error) {
    if (
      version === sendingVersion &&
      currentAuthVersion === authVersion &&
      authenticated.value
    ) {
      errorMessage.value =
        `创建会话失败：${error.message}`
    }
  }
}

async function removeConversation(id) {
  if (!window.confirm('确定删除该会话及其聊天记录吗？')) {
    return
  }

  if (activeConversationId.value === id) {
    stopGeneration()
  }

  const currentAuthVersion = authVersion

  try {
    await deleteConversation(id)

    if (
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }

    conversations.value = conversations.value.filter(
      item => item.id !== id
    )

    if (activeConversationId.value === id) {
      ++selectionVersion
      activeConversationId.value = null
      messages.value = []
      localStorage.removeItem('activeConversationId')
    }
  } catch (error) {
    if (currentAuthVersion === authVersion) {
      errorMessage.value =
        `删除会话失败：${error.message}`
    }
  }
}

async function editConversation(id) {
  const current = conversations.value.find(
    item => item.id === id
  )

  const title = window.prompt(
    '请输入新会话名称',
    current?.title ?? ''
  )

  if (title === null || !title.trim()) {
    return
  }

  const currentAuthVersion = authVersion

  try {
    await renameConversation(id, title.trim())

    if (
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }

    const item = conversations.value.find(
      conversation => conversation.id === id
    )

    if (item) {
      item.title = title.trim()
    }
  } catch (error) {
    if (currentAuthVersion === authVersion) {
      errorMessage.value =
        `重命名失败：${error.message}`
    }
  }
}

// SSE 数据可能跨多个网络分块，因此使用缓冲区按空行分割事件。
function consumeSseBuffer(state, onEvent, flush = false) {
  state.buffer = state.buffer.replace(/\r\n/g, "\n").replace(/\r/g, "\n");
  let boundary;
  while ((boundary = state.buffer.indexOf("\n\n")) !== -1) {
    const raw = state.buffer.slice(0, boundary);
    state.buffer = state.buffer.slice(boundary + 2);
    parseSseEvent(raw, onEvent);
  }
  if (flush && state.buffer.trim()) {
    parseSseEvent(state.buffer, onEvent);
    state.buffer = "";
  }
}

function parseSseEvent(raw, onEvent) {
  let event = "message";
  const data = [];
  for (const line of raw.split("\n")) {
    if (line.startsWith("event:")) event = line.slice(6).trim();
    if (line.startsWith("data:")) data.push(line.slice(5).replace(/^ /, ""));
  }
  if (data.length) onEvent(event, data.join("\n"));
}

async function send() {
  const userMessage = question.value.trim()

  if (!userMessage || loading.value || !authenticated.value) return

  loading.value = true
  errorMessage.value = ''

  const version = ++sendingVersion
  const currentAuthVersion = authVersion
  // 没有会话时自动创建，避免传递 null conversationId。
  if (activeConversationId.value == null) {
    try {
      const conversation = await createConversation()

      if (
        version !== sendingVersion ||
        currentAuthVersion !== authVersion
      ) return

      await loadConversations()

      if (
        version !== sendingVersion ||
        currentAuthVersion !== authVersion
      ) return

      ++selectionVersion
      activeConversationId.value = conversation.id
      messages.value = []

    } catch (error) {
      if (version === sendingVersion) {
        errorMessage.value = `创建会话失败：${error.message}`
        loading.value = false
      }
      return
    }
  }

  const conversationId = activeConversationId.value;
  const controller = new AbortController();
  abortController = controller;
  question.value = "";

  messages.value.push({
    role: "user",
    content: userMessage,
    status: "COMPLETED",
  });
  const assistant = reactive({
    role: "assistant",
    content: "",
    sources: [],
    status: "STREAMING",
  });
  messages.value.push(assistant);
  scrollToBottom();

  let receivedDone = false;
  let receivedError = false;

  try {
    const response = await apiFetch("/api/chat/stream", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "text/event-stream",
      },
      body: JSON.stringify({
        conversationId,
        message: userMessage,
        ragEnabled: ragEnabled.value,
        topK: ragTopK.value,
      }),
      signal: controller.signal,
    });
    if (response.status === 409) {
      throw new Error('当前会话正在生成回答，请稍后重试')
    }

    if (response.status === 404) {
      throw new Error('会话不存在或无权访问')
    }

    if (!response.ok || !response.body) {
      throw new Error(`请求失败：HTTP ${response.status}`)
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    const state = { buffer: "" };
    const onEvent = (event, data) => {
      if (
        version !== sendingVersion ||
        activeConversationId.value !== conversationId
      )
        return;
      if (event === "done" || data === "[DONE]") {
        receivedDone = true;
        assistant.status = "COMPLETED";
      } else if (event === "error") {
        receivedError = true;
        assistant.status = "FAILED";
        errorMessage.value = data || "AI 生成失败";
      } else if (event === "sources") {
        let payload;
        try {
          payload = JSON.parse(data);
        } catch {
          throw new Error("引用来源数据格式错误");
        }
        assistant.sources = Array.isArray(payload.sources)
          ? payload.sources
          : [];
      } else if (event === "message") {
        // assistant 是 reactive 对象，每次追加都会触发界面更新
        assistant.content += data;
        scrollToBottom();
      }
    };

    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      state.buffer += decoder.decode(value, { stream: true });
      consumeSseBuffer(state, onEvent);
      // 已收到业务完成信号，不继续等待连接物理关闭
      if (receivedDone || receivedError) {
        await reader.cancel()
        break
      }
    }
    state.buffer += decoder.decode();
    consumeSseBuffer(state, onEvent, true);
    if (version === sendingVersion) {
      assistant.status =
        receivedError || !receivedDone ? "FAILED" : "COMPLETED";
      if (!receivedDone && !receivedError)
        errorMessage.value = "连接结束，但没有收到完成事件";
    }
  } catch (error) {
    if (version === sendingVersion) {
      assistant.status = controller.signal.aborted ? "CANCELLED" : "FAILED";
      if (!controller.signal.aborted)
        errorMessage.value = `请求异常：${error.message}`;
    }
  } finally {
    if (version === sendingVersion) {
      loading.value = false;
      abortController = null;
    }
  }
}

async function handleLoginSuccess(user) {
  ++authVersion
  ++conversationLoadVersion
  ++selectionVersion

  currentUsername.value = user.username
  authenticated.value = true

  conversations.value = []
  messages.value = []
  activeConversationId.value = null
  errorMessage.value = ''

  try {
    await loadConversations()
  } catch (error) {
    errorMessage.value = `加载会话失败：${error.message}`
  }
}

function handleLogout() {
  ++authVersion
  ++conversationLoadVersion
  ++selectionVersion

  stopGeneration()
  clearToken()

  authenticated.value = false
  currentUsername.value = ''

  conversations.value = []
  messages.value = []
  activeConversationId.value = null
  question.value = ''
  errorMessage.value = ''

  localStorage.removeItem('activeConversationId')
}

function handleAuthExpired() {
  handleLogout();
}

onMounted(async () => {
  window.addEventListener(
    'auth-expired',
    handleAuthExpired
  )

  if (!authenticated.value) {
    return
  }

  const currentAuthVersion = authVersion

  try {
    await loadConversations()

    if (
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }

    const savedId = Number(
      localStorage.getItem('activeConversationId')
    )

    const conversationExists =
      savedId &&
      conversations.value.some(
        item => item.id === savedId
      )

    if (!conversationExists) {
      localStorage.removeItem('activeConversationId')
      return
    }

    await selectConversation(savedId)

    if (
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }
  } catch (error) {
    if (
      currentAuthVersion === authVersion &&
      authenticated.value
    ) {
      errorMessage.value =
        `获取会话列表失败：${error.message}`
    }
  }
})
onBeforeUnmount(() => {
  stopGeneration();
  window.removeEventListener("auth-expired", handleAuthExpired);
});
</script>

<template>
  <AuthView v-if="!authenticated" @login-success="handleLoginSuccess" />
  <div v-else class="app-layout">
    <ConversationSidebar :conversations="conversations" :active-id="activeConversationId" @create="newConversation"
      @select="selectConversation" @delete="removeConversation" @rename="editConversation" />

    <main class="chat-main">
      <header class="chat-header">
        <h2>DeepSeek Clone</h2>
        <span class="subtitle">{{
          activeConversationId ? `会话 #${activeConversationId}` : "新对话"
        }}</span>
        <div class="header-actions">
          <span v-if="currentUsername" class="username">
            {{ currentUsername }}
          </span>

          <button class="logout-button" @click="handleLogout">退出登录</button>
        </div>
      </header>

      <div ref="messagesElement" class="message-list">
        <div v-if="messages.length === 0" class="empty-state">
          开始一个新对话吧
        </div>
        <div v-for="(item, index) in messages" :key="item.id ?? index" class="message-row"
          :class="item.role === 'user' ? 'user-row' : 'assistant-row'">
          <div class="message-bubble">
            <div class="role-label">
              {{ item.role === "user" ? "你" : "DeepSeek" }}
            </div>
            <div class="message-content">
              {{
                item.content || (item.status === "STREAMING" ? "正在思考…" : "")
              }}
            </div>
            <div v-if="item.sources?.length" class="message-sources">
              <div class="sources-title">引用来源</div>
              <div v-for="source in item.sources" :key="`${source.documentId}-${source.chunkId}`" class="source-item">
                <span>{{ source.citation }}</span>
                <span>{{ source.filename || `文档 ${source.documentId}` }}</span>
                <span v-if="source.chunkIndex != null">片段 {{ source.chunkIndex }}</span>
              </div>
            </div>
            <div v-if="item.status === 'FAILED' || item.status === 'CANCELLED'" class="status-note">
              {{ item.status === "FAILED" ? "生成失败" : "已取消" }}
            </div>
          </div>
        </div>
      </div>

      <div class="composer">
        <p v-if="errorMessage" class="error-message">{{ errorMessage }}</p>
        <textarea v-model="question" placeholder="给 DeepSeek 发送消息（Enter 发送，Shift+Enter 换行）" rows="3" :disabled="loading"
          @keydown.enter.exact.prevent="send" />
        <div class="composer-actions">
          <div class="rag-controls">
            <label class="rag-toggle">
              <input v-model="ragEnabled" type="checkbox" :disabled="loading" />
              知识库问答
            </label>
            <label v-if="ragEnabled" class="rag-top-k">
              检索数量
              <select v-model.number="ragTopK" :disabled="loading">
                <option v-for="value in 10" :key="value" :value="value">{{ value }}</option>
              </select>
            </label>
          </div>
          <div>
            <button v-if="loading" class="stop-button" @click="stopGeneration">
              停止生成
            </button>
            <button v-else class="send-button" :disabled="!question.trim()" @click="send">
              发送
            </button>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.app-layout {
  display: flex;
  width: 100%;
  height: 100vh;
  overflow: hidden;
}

.chat-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: #fff;
}

.chat-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 18px 30px;
  border-bottom: 1px solid #e5e7eb;
}

.chat-header h2 {
  margin: 0;
  font-size: 20px;
  color: #1f2937;
}

.subtitle {
  font-size: 13px;
  color: #6b7280;
}

.message-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 28px max(20px, calc((100% - 840px) / 2));
}

.empty-state {
  text-align: center;
  color: #9ca3af;
  margin-top: 20vh;
}

.message-sources {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid #e5e7eb;
  color: #6b7280;
  font-size: 12px;
}

.sources-title {
  margin-bottom: 6px;
  color: #374151;
  font-weight: 600;
}

.source-item {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}

.message-row {
  display: flex;
  margin-bottom: 20px;
}

.user-row {
  justify-content: flex-end;
}

.assistant-row {
  justify-content: flex-start;
}

.message-bubble {
  max-width: min(85%, 680px);
  padding: 14px 18px;
  border-radius: 14px;
  background: #f3f4f6;
  color: #1f2937;
}

.user-row .message-bubble {
  background: #e6efff;
}

.role-label {
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 7px;
  color: #64748b;
}

.message-content {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.65;
}

.status-note {
  color: #b45309;
  font-size: 12px;
  margin-top: 8px;
}

.composer {
  padding: 16px max(20px, calc((100% - 840px) / 2)) 22px;
  border-top: 1px solid #f0f0f0;
}

.composer textarea {
  width: 100%;
  resize: vertical;
  min-height: 82px;
  border: 1px solid #d1d5db;
  border-radius: 12px;
  padding: 14px;
  font: inherit;
  color: #111827;
  background: #fff;
}

.composer textarea:focus {
  outline: 2px solid #93c5fd;
  border-color: #3b82f6;
}

.composer-actions {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-top: 8px;
}

.rag-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  color: #475569;
  font-size: 13px;
}

.rag-toggle,
.rag-top-k {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.rag-top-k select {
  padding: 4px 7px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #fff;
}

.composer-actions button {
  padding: 10px 24px;
  border: 0;
  border-radius: 9px;
  cursor: pointer;
}

.send-button {
  background: #2563eb;
  color: white;
}

.send-button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.stop-button {
  background: #fee2e2;
  color: #991b1b;
}

.error-message {
  margin: 0 0 8px;
  color: #b91c1c;
  font-size: 13px;
}

.chat-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 18px 30px;
  border-bottom: 1px solid #e5e7eb;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

.username {
  color: #64748b;
  font-size: 13px;
}

.logout-button {
  padding: 8px 14px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #fff;
  color: #475569;
  cursor: pointer;
}

.logout-button:hover {
  background: #f8fafc;
  color: #dc2626;
}

@media (max-width: 640px) {
  .chat-header {
    padding: 12px;
  }

  .message-list {
    padding: 16px;
  }

  .composer {
    padding: 12px;
  }
}
</style>
