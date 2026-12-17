<script setup>
import { ref, reactive, computed, onMounted, onBeforeUnmount, nextTick } from "vue";
import "highlight.js/styles/github.css";
import { renderMarkdown } from "./utils/markdown.js";
import ConversationSidebar from "./components/ConversationSidebar.vue";
import AuthView from "./components/AuthView.vue";
import LlmSettingsModal from "./components/LlmSettingsModal.vue";
import KnowledgeBaseView from "./components/KnowledgeBaseView.vue";
import { getToken, clearToken, apiFetch } from "./api/http";
import { getAllLlmConfigs } from "./api/settings.js";
import {
  getConversations,
  createConversation,
  getMessages,
  deleteConversation,
  renameConversation,
  pinConversation,
} from "./api/conversation.js";

const conversations = ref([]);
const activeConversationId = ref(null);
const messages = ref([]);
const question = ref("");
const ragEnabled = ref(false);
const ragTopK = ref(5);
const thinkingEnabled = ref(false);
const webSearchEnabled = ref(false);
const loading = ref(false);
const errorMessage = ref("");
const messagesElement = ref(null);
const copiedMessageKey = ref(null);
const editingMessageId = ref(null);
const editingDraft = ref("");
let copiedResetTimer = null;

const authenticated = ref(Boolean(getToken()));
const currentUsername = ref("");
const creatingConversation = ref(false);
const activeView = ref("chat"); // 'chat' | 'knowledge'
const llmSettingsOpen = ref(false);
const llmSettingsTab = ref("deepseek");
const llmConfigLoaded = ref(false);
const llmConfigs = ref({
  deepseek: {
    configured: false,
    provider: "deepseek",
    maskedApiKey: "",
    updatedAt: null,
  },
  embedding: {
    configured: false,
    provider: "embedding",
    maskedApiKey: "",
    updatedAt: null,
  },
});

function openLlmSettings(tab = "deepseek") {
  llmSettingsTab.value = tab === "embedding" ? "embedding" : "deepseek";
  llmSettingsOpen.value = true;
}
const activeConversationTitle = computed(() => {
  if (!activeConversationId.value) return "新对话";
  const item = conversations.value.find(
    (c) => c.id === activeConversationId.value
  );
  return item?.title || `会话 #${activeConversationId.value}`;
});
let abortController = null;
let selectionVersion = 0;
let sendingVersion = 0;
let authVersion = 0
let conversationLoadVersion = 0
let loadedConversationId = null
let messageKeySeed = 0
const emptyConversationIds = new Set()

function scrollToBottom() {
  nextTick(() => {
    if (messagesElement.value) {
      messagesElement.value.scrollTop = messagesElement.value.scrollHeight;
    }
  });
}

function parseJsonArray(raw) {
  if (!raw) return [];
  if (Array.isArray(raw)) return raw;
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function getVisibleSources(item) {
  const list = item?.sources;
  if (!Array.isArray(list) || list.length === 0) return [];
  if (item.status === "STREAMING" || !item.content) return list;
  const cited = list.filter(
    (source) => source?.citation && item.content.includes(source.citation)
  );
  return cited.length > 0 ? cited : list;
}

async function copyText(text) {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text);
    return;
  }
  const textarea = document.createElement("textarea");
  textarea.value = text;
  textarea.style.position = "fixed";
  textarea.style.opacity = "0";
  document.body.appendChild(textarea);
  textarea.select();
  document.execCommand("copy");
  document.body.removeChild(textarea);
}

async function copyMessageContent(item, key) {
  const text = item?.content ?? "";
  if (!text) return;
  try {
    await copyText(text);
    copiedMessageKey.value = key;
    if (copiedResetTimer) {
      clearTimeout(copiedResetTimer);
    }
    copiedResetTimer = setTimeout(() => {
      if (copiedMessageKey.value === key) {
        copiedMessageKey.value = null;
      }
      copiedResetTimer = null;
    }, 1500);
  } catch {
    errorMessage.value = "复制失败，请手动选中复制";
  }
}

async function handleMessageListClick(event) {
  const button = event.target?.closest?.(".md-copy-btn");
  if (!button) return;

  const codeEl = button.closest(".md-code-block")?.querySelector("pre code");
  const codeText = codeEl?.textContent ?? "";
  if (!codeText) return;

  try {
    await navigator.clipboard.writeText(codeText);
    const original = button.textContent;
    button.textContent = "已复制";
    button.classList.add("copied");
    setTimeout(() => {
      button.textContent = original || "复制";
      button.classList.remove("copied");
    }, 1500);
  } catch {
    button.textContent = "复制失败";
    setTimeout(() => {
      button.textContent = "复制";
    }, 1500);
  }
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

async function loadLlmConfig() {
  const currentAuthVersion = authVersion
  try {
    const data = await getAllLlmConfigs()
    if (currentAuthVersion !== authVersion || !authenticated.value) {
      return
    }
    const ds = data?.deepseek
    const emb = data?.embedding
    llmConfigs.value = {
      deepseek: {
        configured: Boolean(ds?.configured),
        provider: ds?.provider || 'deepseek',
        maskedApiKey: ds?.maskedApiKey || '',
        updatedAt: ds?.updatedAt || null,
      },
      embedding: {
        configured: Boolean(emb?.configured),
        provider: emb?.provider || 'embedding',
        maskedApiKey: emb?.maskedApiKey || '',
        updatedAt: emb?.updatedAt || null,
      },
    }
    llmConfigLoaded.value = true
  } catch {
    // 配置读取失败时不阻塞页面加载，后端发送时仍会校验 428
  }
}

function handleLlmConfigUpdated({ provider, config }) {
  const key = provider === 'embedding' ? 'embedding' : 'deepseek'
  llmConfigs.value = {
    ...llmConfigs.value,
    [key]: {
      configured: Boolean(config?.configured),
      provider: config?.provider || key,
      maskedApiKey: config?.maskedApiKey || '',
      updatedAt: config?.updatedAt || null,
    },
  }
  llmConfigLoaded.value = true
  if (config?.configured && errorMessage.value.includes('API Key')) {
    errorMessage.value = ''
  }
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
  activeView.value = "chat";
  cancelEditMessage();
  if (loading.value) stopGeneration();
  const version = ++selectionVersion;
  activeConversationId.value = id;
  loadedConversationId = null;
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
      reasoning: item.reasoningContent ?? "",
      reasoningExpanded: false,
      sources: parseJsonArray(item.sourcesJson ?? item.sources),
      webSources: parseJsonArray(item.webSourcesJson ?? item.webSources),
      webSourcesExpanded: false,
      status: item.status,
    }));
    loadedConversationId = id;
    if (messages.value.length === 0) {
      emptyConversationIds.add(id);
    } else {
      emptyConversationIds.delete(id);
    }
    scrollToBottom();
  } catch (error) {
    if (version === selectionVersion)
      errorMessage.value = `加载历史消息失败：${error.message}`;
  }
}

async function newConversation() {
  activeView.value = "chat";
  cancelEditMessage();
  if (creatingConversation.value) {
    return
  }

  // 当前已处于一个空白对话中，不重复创建新对话
  if (
    activeConversationId.value != null &&
    loadedConversationId === activeConversationId.value &&
    messages.value.length === 0
  ) {
    errorMessage.value = ''
    return
  }

  // 列表中已存在刚新建且尚未发送消息的空对话时，直接切换过去，不重复创建
  const existingEmpty = conversations.value.find(
    item => emptyConversationIds.has(item.id)
  )
  if (existingEmpty) {
    if (activeConversationId.value !== existingEmpty.id) {
      await selectConversation(existingEmpty.id)
    } else {
      errorMessage.value = ''
    }
    return
  }

  stopGeneration()

  // stopGeneration 已经递增 sendingVersion
  const version = sendingVersion
  const currentAuthVersion = authVersion
  creatingConversation.value = true

  try {
    const conversation = await createConversation()

    if (
      version !== sendingVersion ||
      currentAuthVersion !== authVersion ||
      !authenticated.value
    ) {
      return
    }

    emptyConversationIds.add(conversation.id)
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
  } finally {
    creatingConversation.value = false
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

    emptyConversationIds.delete(id)
    conversations.value = conversations.value.filter(
      item => item.id !== id
    )

    if (activeConversationId.value === id) {
      ++selectionVersion
      activeConversationId.value = null
      loadedConversationId = null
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

async function togglePinConversation(id, pinned) {
  const currentAuthVersion = authVersion
  try {
    await pinConversation(id, pinned)
    if (currentAuthVersion !== authVersion || !authenticated.value) {
      return
    }
    await loadConversations()
  } catch (error) {
    if (currentAuthVersion === authVersion) {
      errorMessage.value = `${pinned ? '置顶' : '取消置顶'}失败：${error.message}`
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

function startEditMessage(item) {
  if (loading.value || item?.id == null) return;
  editingMessageId.value = item.id;
  editingDraft.value = item.content ?? "";
  errorMessage.value = "";
}

function cancelEditMessage() {
  editingMessageId.value = null;
  editingDraft.value = "";
}

async function syncMessageIds(conversationId, version) {
  try {
    const history = await getMessages(conversationId);
    if (
      version !== sendingVersion ||
      activeConversationId.value !== conversationId ||
      !authenticated.value
    ) {
      return;
    }
    const localList = messages.value;
    if (history.length === localList.length) {
      for (let i = 0; i < history.length; i++) {
        if (localList[i].id == null && localList[i].role === history[i].role) {
          localList[i].id = history[i].id;
        }
      }
    }
  } catch {
    // 静默忽略 ID 同步失败，不影响当前显示
  }
}

function checkApiKeysBeforeSend() {
  if (llmConfigLoaded.value && !llmConfigs.value.deepseek.configured) {
    errorMessage.value = '请先在右上角「API 设置」中配置您自己的 DeepSeek API Key'
    openLlmSettings('deepseek')
    return false
  }
  if (llmConfigLoaded.value && ragEnabled.value && !llmConfigs.value.embedding.configured) {
    errorMessage.value = '开启知识库问答前，请先在「API 设置」中配置向量模型 API Key'
    openLlmSettings('embedding')
    return false
  }
  return true
}

async function executeStream({ url, conversationId, userMessage, version }) {
  loadedConversationId = conversationId;
  emptyConversationIds.delete(conversationId);
  const controller = new AbortController();
  abortController = controller;

  messages.value.push({
    clientKey: `local-${++messageKeySeed}`,
    role: "user",
    content: userMessage,
    status: "COMPLETED",
  });
  const assistant = reactive({
    clientKey: `local-${++messageKeySeed}`,
    role: "assistant",
    content: "",
    reasoning: "",
    reasoningExpanded: true,
    thinkingEnabled: thinkingEnabled.value,
    webSearchEnabled: webSearchEnabled.value,
    webSources: [],
    webSourcesExpanded: true,
    sources: [],
    status: "STREAMING",
  });
  messages.value.push(assistant);
  scrollToBottom();

  let receivedDone = false;
  let receivedError = false;

  try {
    const response = await apiFetch(url, {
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
        thinkingEnabled: thinkingEnabled.value,
        webSearchEnabled: webSearchEnabled.value,
      }),
      signal: controller.signal,
    });
    if (response.status === 428) {
      let detail = '请先配置您自己的 API Key'
      try {
        const errJson = await response.json()
        if (errJson?.message) detail = errJson.message
      } catch {
        // ignore
      }
      const isEmbedding = detail.includes('向量模型') || detail.includes('Embedding')
      const missingKey = isEmbedding ? 'embedding' : 'deepseek'
      llmConfigs.value = {
        ...llmConfigs.value,
        [missingKey]: { ...llmConfigs.value[missingKey], configured: false, maskedApiKey: '' },
      }
      llmConfigLoaded.value = true
      openLlmSettings(missingKey)
      throw new Error(detail)
    }

    if (response.status === 409) {
      throw new Error('当前会话正在生成回答，请稍后重试')
    }

    if (response.status === 404) {
      throw new Error('会话或消息不存在，请刷新后重试')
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
      } else if (event === "web_sources") {
        let payload;
        try {
          payload = JSON.parse(data);
        } catch {
          throw new Error("联网来源数据格式错误");
        }
        assistant.webSources = Array.isArray(payload.sources)
          ? payload.sources
          : [];
        scrollToBottom();
      } else if (event === "title") {
        const newTitle = data.trim();
        if (newTitle) {
          const item = conversations.value.find(
            (c) => c.id === conversationId
          );
          if (item) {
            item.title = newTitle;
          }
        }
      } else if (event === "reasoning") {
        assistant.reasoning += data;
        scrollToBottom();
      } else if (event === "message") {
        assistant.content += data;
        scrollToBottom();
      }
    };

    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      state.buffer += decoder.decode(value, { stream: true });
      consumeSseBuffer(state, onEvent);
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
      syncMessageIds(conversationId, version);
    }
  }
}

async function send() {
  const userMessage = question.value.trim()

  if (!userMessage || loading.value || !authenticated.value) return
  if (!checkApiKeysBeforeSend()) return

  cancelEditMessage()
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
  question.value = "";

  await executeStream({
    url: "/api/chat/stream",
    conversationId,
    userMessage,
    version,
  });
}

async function submitEditMessage(item, index) {
  const newMessage = editingDraft.value.trim();
  if (!newMessage || loading.value || !authenticated.value || item?.id == null) {
    return;
  }
  if (!checkApiKeysBeforeSend()) return;

  const conversationId = activeConversationId.value;
  if (conversationId == null) return;

  const targetMessageId = item.id;
  cancelEditMessage();
  loading.value = true;
  errorMessage.value = "";

  const version = ++sendingVersion;
  // 截断该条消息及其之后的全部消息，再以新内容重新发起流式生成
  messages.value = messages.value.slice(0, index);

  await executeStream({
    url: `/api/chat/messages/${targetMessageId}/edit`,
    conversationId,
    userMessage: newMessage,
    version,
  });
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
  loadedConversationId = null
  emptyConversationIds.clear()
  creatingConversation.value = false
  errorMessage.value = ''

  try {
    await Promise.all([loadConversations(), loadLlmConfig()])
  } catch (error) {
    errorMessage.value = `加载会话失败：${error.message}`
  }
}

function handleLogout() {
  ++authVersion
  ++conversationLoadVersion
  ++selectionVersion

  stopGeneration()
  cancelEditMessage()
  clearToken()

  authenticated.value = false
  currentUsername.value = ''
  activeView.value = 'chat'
  llmSettingsOpen.value = false
  llmSettingsTab.value = 'deepseek'
  llmConfigLoaded.value = false
  llmConfigs.value = {
    deepseek: {
      configured: false,
      provider: 'deepseek',
      maskedApiKey: '',
      updatedAt: null,
    },
    embedding: {
      configured: false,
      provider: 'embedding',
      maskedApiKey: '',
      updatedAt: null,
    },
  }

  conversations.value = []
  messages.value = []
  activeConversationId.value = null
  loadedConversationId = null
  emptyConversationIds.clear()
  creatingConversation.value = false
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
    await Promise.all([loadConversations(), loadLlmConfig()])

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
  if (copiedResetTimer) {
    clearTimeout(copiedResetTimer);
    copiedResetTimer = null;
  }
  window.removeEventListener("auth-expired", handleAuthExpired);
});
</script>

<template>
  <Transition name="view-fade" mode="out-in">
    <AuthView v-if="!authenticated" key="auth" @login-success="handleLoginSuccess" />
    <div v-else key="app" class="app-layout">
      <ConversationSidebar :conversations="conversations" :active-id="activeConversationId" :active-view="activeView"
        @create="newConversation" @select="selectConversation" @delete="removeConversation" @rename="editConversation"
        @pin="togglePinConversation" @open-knowledge="activeView = 'knowledge'" />

      <main class="chat-main">
        <header class="chat-header">
          <h2>DeepSeek Clone</h2>
          <span :key="activeView === 'knowledge' ? 'knowledge' : activeConversationTitle" class="subtitle">
            {{ activeView === "knowledge" ? "知识库管理" : activeConversationTitle }}
          </span>
          <div class="header-actions">
            <span v-if="currentUsername" class="username">
              {{ currentUsername }}
            </span>

            <button
              type="button"
              class="nav-button"
              :class="{ active: activeView === 'knowledge' }"
              @click="activeView = activeView === 'knowledge' ? 'chat' : 'knowledge'"
            >
              {{ activeView === "knowledge" ? "返回对话" : "知识库" }}
            </button>

            <button
              type="button"
              class="settings-button"
              :class="{ unconfigured: llmConfigLoaded && !llmConfigs.deepseek.configured }"
              @click="openLlmSettings('deepseek')"
            >
              <span
                class="settings-dot"
                :class="llmConfigs.deepseek.configured ? 'ok' : 'warn'"
              />
              API 设置
            </button>

            <button class="logout-button" @click="handleLogout">退出登录</button>
          </div>
        </header>

        <KnowledgeBaseView
          v-if="activeView === 'knowledge'"
          :embedding-configured="llmConfigs.embedding.configured"
          @open-embedding-settings="openLlmSettings('embedding')"
          @back-to-chat="activeView = 'chat'"
        />

        <template v-else>

        <div ref="messagesElement" class="message-list" @click="handleMessageListClick">
          <Transition name="soft-fade">
            <div v-if="messages.length === 0" class="empty-state">
              开始一个新对话吧
            </div>
          </Transition>
          <TransitionGroup name="msg-fade" tag="div">
            <div v-for="(item, index) in messages" :key="item.id ?? item.clientKey ?? index" class="message-row"
              :class="item.role === 'user' ? 'user-row' : 'assistant-row'">
              <div class="message-bubble">
                <div class="role-label">
                  <span>{{ item.role === "user" ? "你" : "DeepSeek" }}</span>
                  <div class="msg-actions">
                    <button
                      v-if="item.role === 'user' && item.id != null && !loading && editingMessageId !== item.id"
                      type="button"
                      class="msg-copy-btn"
                      @click="startEditMessage(item)"
                    >
                      编辑
                    </button>
                    <button
                      v-if="item.content && item.status !== 'STREAMING'"
                      type="button"
                      class="msg-copy-btn"
                      :class="{ copied: copiedMessageKey === (item.id ?? item.clientKey ?? index) }"
                      @click="copyMessageContent(item, item.id ?? item.clientKey ?? index)"
                    >
                      {{ copiedMessageKey === (item.id ?? item.clientKey ?? index) ? "已复制" : "复制" }}
                    </button>
                  </div>
                </div>
                <div
                  v-if="item.role === 'assistant' && item.status === 'STREAMING' && item.webSearchEnabled && !item.webSources?.length && !item.content && !item.reasoning"
                  class="search-status shimmer-text"
                >
                  正在联网搜索…
                </div>
                <div
                  v-if="item.role === 'assistant' && (item.reasoning || (item.status === 'STREAMING' && item.thinkingEnabled && !item.content))"
                  class="reasoning-box"
                >
                  <button
                    type="button"
                    class="reasoning-toggle"
                    @click="item.reasoningExpanded = !item.reasoningExpanded"
                  >
                    <span :class="{ 'shimmer-text': item.status === 'STREAMING' && !item.content }">
                      {{
                        item.status === "STREAMING" && !item.content
                          ? "深度思考中…"
                          : "已深度思考"
                      }}
                    </span>
                    <span class="reasoning-arrow" :class="{ open: item.reasoningExpanded }">▸</span>
                  </button>
                  <div class="collapse-grid" :class="{ expanded: item.reasoningExpanded }">
                    <div class="collapse-inner">
                      <div
                        class="reasoning-content markdown-body"
                        v-html="item.reasoning ? renderMarkdown(item.reasoning) : '正在思考…'"
                      />
                    </div>
                  </div>
                </div>
                <div
                  v-if="item.role === 'assistant' && (item.content || (item.status === 'STREAMING' && !item.thinkingEnabled && !item.webSearchEnabled))"
                  class="markdown-body"
                  :class="{ 'is-streaming': item.status === 'STREAMING' && item.content }"
                  v-html="item.content ? renderMarkdown(item.content) : '<span class=&quot;shimmer-text&quot;>正在思考…</span>'"
                />
                <div
                  v-else-if="item.role === 'user' && editingMessageId === item.id"
                  class="edit-box"
                >
                  <textarea
                    v-model="editingDraft"
                    class="edit-textarea"
                    rows="3"
                    placeholder="编辑您的消息…"
                    @keydown.ctrl.enter.prevent="submitEditMessage(item, index)"
                    @keydown.esc="cancelEditMessage"
                  />
                  <div class="edit-footer">
                    <span v-if="index < messages.length - 1" class="edit-hint">
                      保存后将从此处重新生成后续回复
                    </span>
                    <div class="edit-actions">
                      <button
                        type="button"
                        class="edit-cancel-btn"
                        @click="cancelEditMessage"
                      >
                        取消
                      </button>
                      <button
                        type="button"
                        class="edit-submit-btn"
                        :disabled="!editingDraft.trim() || loading"
                        @click="submitEditMessage(item, index)"
                      >
                        保存并发送
                      </button>
                    </div>
                  </div>
                </div>
                <div
                  v-else-if="item.role === 'user'"
                  class="markdown-body user-markdown"
                  v-html="renderMarkdown(item.content)"
                />
                <div v-if="item.webSources?.length" class="message-sources">
                  <button
                    type="button"
                    class="reasoning-toggle"
                    @click="item.webSourcesExpanded = !item.webSourcesExpanded"
                  >
                    <span>联网搜索来源（{{ item.webSources.length }}）</span>
                    <span class="reasoning-arrow" :class="{ open: item.webSourcesExpanded }">▸</span>
                  </button>
                  <div class="collapse-grid" :class="{ expanded: item.webSourcesExpanded }">
                    <div class="collapse-inner">
                      <div class="web-source-list">
                        <a
                          v-for="source in item.webSources"
                          :key="`${source.citation}-${source.url}`"
                          :href="source.url"
                          target="_blank"
                          rel="noopener noreferrer"
                          class="web-source-item"
                          :title="source.snippet || source.title"
                        >
                          <span class="web-source-citation">{{ source.citation }}</span>
                          <span class="web-source-title">{{ source.title }}</span>
                          <span v-if="source.source" class="web-source-host">{{ source.source }}</span>
                        </a>
                      </div>
                    </div>
                  </div>
                </div>
                <div v-if="getVisibleSources(item).length" class="message-sources">
                  <div class="sources-title">引用来源</div>
                  <div v-for="source in getVisibleSources(item)" :key="`${source.documentId}-${source.chunkId}`" class="source-item">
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
          </TransitionGroup>
        </div>

        <div class="composer">
          <Transition name="soft-fade">
            <div v-if="llmConfigLoaded && !llmConfigs.deepseek.configured" class="api-key-banner">
              <span>尚未配置您的 DeepSeek API Key，请先配置后再发起对话。</span>
              <button type="button" class="api-key-banner-btn" @click="openLlmSettings('deepseek')">
                去配置
              </button>
            </div>
            <div v-else-if="llmConfigLoaded && ragEnabled && !llmConfigs.embedding.configured" class="api-key-banner">
              <span>已开启知识库问答，请先配置您的向量模型（Embedding）API Key。</span>
              <button type="button" class="api-key-banner-btn" @click="openLlmSettings('embedding')">
                去配置
              </button>
            </div>
          </Transition>
          <Transition name="soft-fade">
            <p v-if="errorMessage" class="error-message">{{ errorMessage }}</p>
          </Transition>
          <textarea v-model="question" placeholder="给 DeepSeek 发送消息（Enter 发送，Shift+Enter 换行）" rows="3" :disabled="loading"
            @keydown.enter.exact.prevent="send" />
          <div class="composer-actions">
            <div class="rag-controls">
              <button
                type="button"
                class="mode-toggle"
                :class="{ active: thinkingEnabled }"
                :disabled="loading"
                @click="thinkingEnabled = !thinkingEnabled"
              >
                深度思考
              </button>
              <button
                type="button"
                class="mode-toggle"
                :class="{ active: webSearchEnabled }"
                :disabled="loading"
                @click="webSearchEnabled = !webSearchEnabled"
              >
                智能搜索
              </button>
              <label class="rag-toggle">
                <input v-model="ragEnabled" type="checkbox" :disabled="loading" />
                知识库问答
              </label>
              <Transition name="soft-fade">
                <label v-if="ragEnabled" class="rag-top-k">
                  检索数量
                  <select v-model.number="ragTopK" :disabled="loading">
                    <option v-for="value in 10" :key="value" :value="value">{{ value }}</option>
                  </select>
                </label>
              </Transition>
            </div>
            <div>
              <Transition name="btn-swap" mode="out-in">
                <button v-if="loading" key="stop" class="stop-button" @click="stopGeneration">
                  停止生成
                </button>
                <button v-else key="send" class="send-button" :disabled="!question.trim()" @click="send">
                  发送
                </button>
              </Transition>
            </div>
          </div>
        </div>
        </template>
      </main>

      <LlmSettingsModal
        :open="llmSettingsOpen"
        :initial-tab="llmSettingsTab"
        :configs="llmConfigs"
        @close="llmSettingsOpen = false"
        @updated="handleLlmConfigUpdated"
      />
    </div>
  </Transition>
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
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 7px;
  color: #64748b;
}

.msg-copy-btn {
  padding: 2px 8px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.85);
  color: #475569;
  font-size: 11px;
  font-weight: 500;
  cursor: pointer;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.15s ease, border-color 0.15s ease, color 0.15s ease, background-color 0.15s ease;
}

.message-bubble:hover .msg-copy-btn,
.msg-copy-btn:focus-visible,
.msg-copy-btn.copied {
  opacity: 1;
  pointer-events: auto;
}

@media (hover: none) {
  .msg-copy-btn {
    opacity: 0.8;
    pointer-events: auto;
  }
}

.msg-copy-btn:hover {
  border-color: #93c5fd;
  color: #1d4ed8;
  background: #ffffff;
}

.msg-copy-btn.copied {
  border-color: #86efac;
  color: #15803d;
  background: #f0fdf4;
}

.msg-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.edit-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: min(460px, 68vw);
}

.edit-textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 10px 12px;
  border: 1px solid #93c5fd;
  border-radius: 8px;
  background: #ffffff;
  color: #0f172a;
  font: inherit;
  line-height: 1.55;
  resize: vertical;
}

.edit-textarea:focus {
  outline: none;
  border-color: #2563eb;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.edit-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.edit-hint {
  font-size: 12px;
  color: #64748b;
}

.edit-actions {
  display: flex;
  gap: 8px;
  margin-left: auto;
}

.edit-cancel-btn,
.edit-submit-btn {
  padding: 5px 12px;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}

.edit-cancel-btn {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #475569;
}

.edit-cancel-btn:hover {
  background: #f8fafc;
}

.edit-submit-btn {
  border: 1px solid #2563eb;
  background: #2563eb;
  color: #ffffff;
}

.edit-submit-btn:hover:not(:disabled) {
  background: #1d4ed8;
}

.edit-submit-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.message-content {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.65;
}

.markdown-body {
  line-height: 1.7;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.markdown-body :deep(> *:first-child) {
  margin-top: 0;
}

.markdown-body :deep(> *:last-child) {
  margin-bottom: 0;
}

.markdown-body :deep(p) {
  margin: 0.55em 0;
}

.markdown-body :deep(h1),
.markdown-body :deep(h2),
.markdown-body :deep(h3),
.markdown-body :deep(h4) {
  margin: 0.9em 0 0.45em;
  font-weight: 600;
  line-height: 1.35;
  color: #111827;
}

.markdown-body :deep(h1) {
  font-size: 1.35em;
}

.markdown-body :deep(h2) {
  font-size: 1.2em;
}

.markdown-body :deep(h3) {
  font-size: 1.08em;
}

.markdown-body :deep(ul),
.markdown-body :deep(ol) {
  margin: 0.5em 0;
  padding-left: 1.5em;
}

.markdown-body :deep(li) {
  margin: 0.25em 0;
}

.markdown-body :deep(blockquote) {
  margin: 0.65em 0;
  padding: 6px 12px;
  border-left: 3px solid #93c5fd;
  background: #f8fafc;
  color: #475569;
  border-radius: 0 6px 6px 0;
}

.markdown-body :deep(code:not(.hljs)) {
  padding: 2px 5px;
  border-radius: 4px;
  background: #e2e8f0;
  color: #0f172a;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 0.88em;
}

.markdown-body :deep(.md-code-block) {
  margin: 0.75em 0;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  overflow: hidden;
  background: #fff;
}

.markdown-body :deep(.md-code-header) {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 6px 12px;
  background: #f1f5f9;
  border-bottom: 1px solid #e2e8f0;
  font-size: 12px;
  color: #475569;
}

.markdown-body :deep(.md-code-lang) {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  text-transform: lowercase;
}

.markdown-body :deep(.md-copy-btn) {
  padding: 2px 8px;
  border: 1px solid #cbd5e1;
  border-radius: 5px;
  background: #fff;
  color: #334155;
  font-size: 12px;
  cursor: pointer;
  transition: color 0.15s ease, border-color 0.15s ease, background-color 0.15s ease, transform 0.12s ease;
}

.markdown-body :deep(.md-copy-btn:hover) {
  border-color: #93c5fd;
  color: #1d4ed8;
}

.markdown-body :deep(.md-copy-btn:active) {
  transform: scale(0.95);
}

.markdown-body :deep(.md-copy-btn.copied) {
  border-color: #86efac;
  background: #f0fdf4;
  color: #15803d;
}

.markdown-body :deep(.md-code-block pre) {
  margin: 0;
  padding: 12px 14px;
  overflow-x: auto;
  background: #fff;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 13px;
  line-height: 1.55;
}

.markdown-body :deep(.md-code-block pre code.hljs) {
  padding: 0;
  background: transparent;
}

.markdown-body :deep(table) {
  display: block;
  width: 100%;
  overflow-x: auto;
  margin: 0.75em 0;
  border-collapse: collapse;
  font-size: 13px;
}

.markdown-body :deep(th),
.markdown-body :deep(td) {
  padding: 6px 10px;
  border: 1px solid #cbd5e1;
  text-align: left;
}

.markdown-body :deep(th) {
  background: #f1f5f9;
  font-weight: 600;
}

.markdown-body :deep(a) {
  color: #2563eb;
  text-decoration: none;
}

.markdown-body :deep(a:hover) {
  text-decoration: underline;
}

.markdown-body :deep(hr) {
  margin: 0.9em 0;
  border: 0;
  border-top: 1px solid #e2e8f0;
}

.reasoning-box {
  margin-bottom: 10px;
  padding: 8px 12px;
  border-left: 3px solid #cbd5e1;
  border-radius: 6px;
  background: #f8fafc;
}

.reasoning-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: #475569;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.reasoning-toggle:hover {
  color: #1d4ed8;
}

.reasoning-arrow {
  display: inline-block;
  font-size: 11px;
  transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}

.reasoning-arrow.open {
  transform: rotate(90deg);
}

.collapse-grid {
  display: grid;
  grid-template-rows: 0fr;
  opacity: 0;
  transition: grid-template-rows 0.22s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.18s ease;
}

.collapse-grid.expanded {
  grid-template-rows: 1fr;
  opacity: 1;
}

.collapse-inner {
  overflow: hidden;
}

.reasoning-content {
  margin-top: 6px;
  color: #64748b;
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.user-markdown :deep(code:not(.hljs)) {
  background: rgba(255, 255, 255, 0.7);
}

.user-markdown :deep(blockquote) {
  border-left-color: #93c5fd;
  background: rgba(255, 255, 255, 0.45);
}

.search-status {
  margin-bottom: 8px;
  color: #2563eb;
  font-size: 12px;
}

.web-source-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 8px;
}

.web-source-item {
  display: flex;
  align-items: baseline;
  gap: 6px;
  color: #334155;
  text-decoration: none;
  line-height: 1.45;
}

.web-source-item:hover .web-source-title {
  color: #1d4ed8;
  text-decoration: underline;
}

.web-source-citation {
  color: #2563eb;
  font-weight: 600;
  flex-shrink: 0;
}

.web-source-title {
  overflow: hidden;
  text-overflow: ellipsis;
}

.web-source-host {
  color: #94a3b8;
  font-size: 11px;
  flex-shrink: 0;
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

.composer-actions button.mode-toggle {
  padding: 5px 12px;
  border: 1px solid #cbd5e1;
  border-radius: 999px;
  background: #fff;
  color: #475569;
  font-size: 13px;
  transition: all 0.15s ease;
}

.composer-actions button.mode-toggle:hover:not(:disabled) {
  border-color: #93c5fd;
  color: #1d4ed8;
}

.composer-actions button.mode-toggle.active {
  border-color: #2563eb;
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 600;
}

.composer-actions button.mode-toggle:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.composer-actions button.mode-toggle:active:not(:disabled) {
  transform: scale(0.96);
}

.send-button {
  background: #2563eb;
  color: white;
  transition: background-color 0.15s ease, transform 0.12s ease, opacity 0.15s ease;
}

.send-button:hover:not(:disabled) {
  background: #1d4ed8;
}

.send-button:active:not(:disabled),
.stop-button:active {
  transform: scale(0.96);
}

.send-button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.stop-button {
  background: #fee2e2;
  color: #991b1b;
  transition: background-color 0.15s ease, transform 0.12s ease;
}

.stop-button:hover {
  background: #fecaca;
}

/* 方案一：极简克制流动画 */
.subtitle {
  animation: subtitle-fade 0.2s ease-out;
}

@keyframes subtitle-fade {
  from { opacity: 0.35; transform: translateY(2px); }
  to { opacity: 1; transform: translateY(0); }
}

.msg-fade-enter-active {
  transition: opacity 0.18s ease-out, transform 0.18s cubic-bezier(0.22, 1, 0.36, 1);
}

.msg-fade-enter-from {
  opacity: 0;
  transform: translateY(8px);
}

.soft-fade-enter-active,
.soft-fade-leave-active {
  transition: opacity 0.16s ease, transform 0.16s ease;
}

.soft-fade-enter-from,
.soft-fade-leave-to {
  opacity: 0;
  transform: translateY(4px);
}

.btn-swap-enter-active,
.btn-swap-leave-active {
  transition: opacity 0.14s ease, transform 0.14s ease;
}

.btn-swap-enter-from,
.btn-swap-leave-to {
  opacity: 0;
  transform: scale(0.94);
}

.view-fade-enter-active,
.view-fade-leave-active {
  transition: opacity 0.2s ease;
}

.view-fade-enter-from,
.view-fade-leave-to {
  opacity: 0;
}

.shimmer-text,
.markdown-body :deep(.shimmer-text) {
  display: inline-block;
  background: linear-gradient(90deg, #64748b 25%, #94a3b8 50%, #64748b 75%);
  background-size: 200% 100%;
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  animation: shimmer-slide 1.8s linear infinite;
}

.search-status.shimmer-text {
  background: linear-gradient(90deg, #2563eb 25%, #60a5fa 50%, #2563eb 75%);
  background-size: 200% 100%;
  -webkit-background-clip: text;
  background-clip: text;
}

@keyframes shimmer-slide {
  0% { background-position: 100% 0; }
  100% { background-position: -100% 0; }
}

.markdown-body.is-streaming :deep(> *:last-child)::after {
  content: "";
  display: inline-block;
  width: 2px;
  height: 1em;
  margin-left: 3px;
  vertical-align: -0.14em;
  border-radius: 1px;
  background: #2563eb;
  animation: caret-blink 0.9s ease-in-out infinite;
}

@keyframes caret-blink {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.15; }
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
  gap: 10px;
  flex-shrink: 0;
}

.username {
  color: #64748b;
  font-size: 13px;
  white-space: nowrap;
}

.logout-button {
  padding: 8px 14px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #fff;
  color: #475569;
  cursor: pointer;
  white-space: nowrap;
}

.logout-button:hover {
  background: #f8fafc;
  color: #dc2626;
}

.nav-button {
  padding: 8px 13px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #fff;
  color: #334155;
  font-size: 13px;
  cursor: pointer;
  white-space: nowrap;
}

.nav-button:hover {
  background: #f8fafc;
  border-color: #94a3b8;
  color: #0f172a;
}

.nav-button.active {
  border-color: #2563eb;
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 500;
}

.settings-button {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 8px 13px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #fff;
  color: #334155;
  font-size: 13px;
  cursor: pointer;
}

.settings-button:hover {
  background: #f8fafc;
  border-color: #94a3b8;
  color: #0f172a;
}

.settings-button.unconfigured {
  border-color: #f59e0b;
  background: #fffbeb;
  color: #92400e;
}

.settings-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.settings-dot.ok {
  background: #16a34a;
}

.settings-dot.warn {
  background: #d97706;
}

.api-key-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 12px;
  margin-bottom: 10px;
  border-radius: 8px;
  border: 1px solid #fde68a;
  background: #fffbeb;
  color: #92400e;
  font-size: 13px;
}

.api-key-banner-btn {
  padding: 4px 10px;
  border: 1px solid #d97706;
  border-radius: 6px;
  background: #d97706;
  color: #fff;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
}

.api-key-banner-btn:hover {
  background: #b45309;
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
