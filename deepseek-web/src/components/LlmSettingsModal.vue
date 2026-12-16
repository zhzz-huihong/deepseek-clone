<script setup>
import { ref, computed, watch } from 'vue'
import { saveLlmConfig, deleteLlmConfig, testLlmConfig } from '../api/settings.js'

const TABS = [
  {
    key: 'deepseek',
    label: '对话模型（DeepSeek）',
    title: 'DeepSeek API Key',
    placeholder: 'sk-...',
    unconfiguredHint: '未配置密钥时无法发起对话，请先粘贴您的 DeepSeek API Key 并保存。',
    hint: '接口地址固定为官方 DeepSeek API；出于安全考虑，保存后不会再显示明文密钥。',
  },
  {
    key: 'embedding',
    label: '向量模型（知识库）',
    title: '向量模型 API Key',
    placeholder: 'sk-...',
    unconfiguredHint: '用于知识库文档切分向量化与语义检索，启用「知识库问答」前需先配置。',
    hint: '接口地址与维度由服务端统一配置；出于安全考虑，保存后不会再显示明文密钥。',
  },
]

const props = defineProps({
  open: {
    type: Boolean,
    default: false,
  },
  initialTab: {
    type: String,
    default: 'deepseek',
  },
  configs: {
    type: Object,
    default: () => ({
      deepseek: { configured: false, provider: 'deepseek', maskedApiKey: '', updatedAt: null },
      embedding: { configured: false, provider: 'embedding', maskedApiKey: '', updatedAt: null },
    }),
  },
})

const emit = defineEmits(['close', 'updated'])

const activeTab = ref('deepseek')
const apiKeyInput = ref('')
const showKey = ref(false)
const saving = ref(false)
const testing = ref(false)
const deleting = ref(false)
const feedback = ref({ type: '', text: '' })

const currentTabMeta = computed(
  () => TABS.find((t) => t.key === activeTab.value) || TABS[0]
)

const currentConfig = computed(
  () =>
    props.configs?.[activeTab.value] || {
      configured: false,
      provider: activeTab.value,
      maskedApiKey: '',
      updatedAt: null,
    }
)

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      activeTab.value = props.initialTab === 'embedding' ? 'embedding' : 'deepseek'
      apiKeyInput.value = ''
      showKey.value = false
      feedback.value = { type: '', text: '' }
    }
  }
)

function switchTab(tabKey) {
  if (saving.value || testing.value || deleting.value) return
  if (activeTab.value === tabKey) return
  activeTab.value = tabKey
  apiKeyInput.value = ''
  showKey.value = false
  feedback.value = { type: '', text: '' }
}

function closeModal() {
  if (saving.value || testing.value || deleting.value) return
  emit('close')
}

async function handleTest() {
  const provider = activeTab.value
  const candidate = apiKeyInput.value.trim()
  if (!candidate && !currentConfig.value.configured) {
    feedback.value = { type: 'error', text: `请先输入您的 ${currentTabMeta.value.title}` }
    return
  }

  testing.value = true
  feedback.value = { type: '', text: '' }
  try {
    const result = await testLlmConfig(candidate || null, provider)
    feedback.value = {
      type: 'success',
      text: result?.message || 'API Key 验证通过',
    }
  } catch (error) {
    feedback.value = {
      type: 'error',
      text: error.message || 'API Key 验证失败',
    }
  } finally {
    testing.value = false
  }
}

async function handleSave() {
  const provider = activeTab.value
  const candidate = apiKeyInput.value.trim()
  if (!candidate) {
    feedback.value = { type: 'error', text: `请输入有效的 ${currentTabMeta.value.title}` }
    return
  }

  saving.value = true
  feedback.value = { type: '', text: '' }
  try {
    const updated = await saveLlmConfig(candidate, provider)
    apiKeyInput.value = ''
    showKey.value = false
    feedback.value = { type: 'success', text: 'API Key 已加密保存' }
    emit('updated', { provider, config: updated })
  } catch (error) {
    feedback.value = {
      type: 'error',
      text: error.message || '保存失败',
    }
  } finally {
    saving.value = false
  }
}

async function handleDelete() {
  const provider = activeTab.value
  if (!currentConfig.value.configured) return
  const label = currentTabMeta.value.title
  if (!window.confirm(`确定清除已保存的 ${label} 吗？`)) {
    return
  }

  deleting.value = true
  feedback.value = { type: '', text: '' }
  try {
    await deleteLlmConfig(provider)
    apiKeyInput.value = ''
    feedback.value = { type: 'success', text: '已清除 API Key' }
    emit('updated', {
      provider,
      config: {
        configured: false,
        provider,
        maskedApiKey: '',
        updatedAt: null,
      },
    })
  } catch (error) {
    feedback.value = {
      type: 'error',
      text: error.message || '清除失败',
    }
  } finally {
    deleting.value = false
  }
}
</script>

<template>
  <Transition name="modal-fade">
    <div v-if="open" class="modal-backdrop" @click.self="closeModal">
      <div class="modal-card" role="dialog" aria-modal="true" aria-labelledby="llm-settings-title">
        <div class="modal-header">
          <div>
            <h3 id="llm-settings-title" class="modal-title">API 设置</h3>
            <p class="modal-subtitle">
              分别配置您的对话模型与知识库向量模型 API Key，密钥将加密存储于服务端。
            </p>
          </div>
          <button
            type="button"
            class="close-button"
            aria-label="关闭"
            @click="closeModal"
          >
            ✕
          </button>
        </div>

        <div class="tab-bar" role="tablist">
          <button
            v-for="tab in TABS"
            :key="tab.key"
            type="button"
            role="tab"
            class="tab-button"
            :class="{ active: activeTab === tab.key }"
            :aria-selected="activeTab === tab.key"
            @click="switchTab(tab.key)"
          >
            <span
              class="tab-dot"
              :class="configs?.[tab.key]?.configured ? 'ok' : 'warn'"
            />
            {{ tab.label }}
          </button>
        </div>

        <div class="status-card" :class="{ configured: currentConfig.configured }">
          <span class="status-dot" :class="currentConfig.configured ? 'ok' : 'warn'" />
          <div class="status-info">
            <div class="status-label">
              {{ currentConfig.configured ? `已配置 ${currentTabMeta.title}` : `尚未配置 ${currentTabMeta.title}` }}
            </div>
            <div v-if="currentConfig.configured && currentConfig.maskedApiKey" class="status-masked">
              当前密钥：<code>{{ currentConfig.maskedApiKey }}</code>
            </div>
            <div v-else class="status-masked">
              {{ currentTabMeta.unconfiguredHint }}
            </div>
          </div>
        </div>

        <div class="form-group">
          <label for="provider-api-key" class="form-label">
            {{ currentConfig.configured ? `更新 ${currentTabMeta.title}` : currentTabMeta.title }}
          </label>
          <div class="input-row">
            <input
              id="provider-api-key"
              v-model="apiKeyInput"
              :type="showKey ? 'text' : 'password'"
              class="key-input"
              :placeholder="currentTabMeta.placeholder"
              autocomplete="off"
              spellcheck="false"
              :disabled="saving || testing || deleting"
              @keydown.enter.prevent="handleSave"
            />
            <button
              type="button"
              class="toggle-vis-button"
              @click="showKey = !showKey"
            >
              {{ showKey ? '隐藏' : '显示' }}
            </button>
          </div>
          <p class="form-hint">
            {{ currentTabMeta.hint }}
          </p>
        </div>

        <Transition name="soft-fade">
          <div
            v-if="feedback.text"
            class="feedback-banner"
            :class="feedback.type === 'success' ? 'is-success' : 'is-error'"
          >
            {{ feedback.text }}
          </div>
        </Transition>

        <div class="modal-footer">
          <button
            v-if="currentConfig.configured"
            type="button"
            class="danger-button"
            :disabled="saving || testing || deleting"
            @click="handleDelete"
          >
            {{ deleting ? '清除中…' : '清除 Key' }}
          </button>
          <div class="footer-right">
            <button
              type="button"
              class="secondary-button"
              :disabled="saving || testing || deleting"
              @click="handleTest"
            >
              {{ testing ? '测试中…' : '测试连接' }}
            </button>
            <button
              type="button"
              class="primary-button"
              :disabled="saving || testing || deleting || !apiKeyInput.trim()"
              @click="handleSave"
            >
              {{ saving ? '保存中…' : '保存' }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Transition>
</template>

<style scoped>
.modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 1000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(15, 23, 42, 0.42);
  backdrop-filter: blur(2px);
}

.modal-card {
  width: 100%;
  max-width: 500px;
  padding: 24px;
  border-radius: 14px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  box-shadow: 0 20px 48px rgba(15, 23, 42, 0.16);
}

.modal-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 16px;
}

.modal-title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: #0f172a;
}

.modal-subtitle {
  margin: 4px 0 0;
  font-size: 13px;
  color: #64748b;
  line-height: 1.5;
}

.close-button {
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: #64748b;
  font-size: 15px;
  cursor: pointer;
}

.close-button:hover {
  background: #f1f5f9;
  color: #0f172a;
}

.tab-bar {
  display: flex;
  gap: 6px;
  padding: 4px;
  margin-bottom: 16px;
  border-radius: 10px;
  background: #f1f5f9;
}

.tab-button {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 8px 10px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: #475569;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.tab-button:hover {
  color: #0f172a;
}

.tab-button.active {
  background: #ffffff;
  color: #0f172a;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}

.tab-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.tab-dot.ok {
  background: #16a34a;
}

.tab-dot.warn {
  background: #d97706;
}

.status-card {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  margin-bottom: 18px;
  border-radius: 10px;
  border: 1px solid #fde68a;
  background: #fffbeb;
}

.status-card.configured {
  border-color: #bbf7d0;
  background: #f0fdf4;
}

.status-dot {
  width: 9px;
  height: 9px;
  margin-top: 5px;
  border-radius: 999px;
  flex-shrink: 0;
}

.status-dot.ok {
  background: #16a34a;
}

.status-dot.warn {
  background: #d97706;
}

.status-label {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}

.status-masked {
  margin-top: 3px;
  font-size: 12px;
  color: #475569;
}

.status-masked code {
  padding: 1px 6px;
  border-radius: 4px;
  background: rgba(15, 23, 42, 0.06);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.form-group {
  margin-bottom: 16px;
}

.form-label {
  display: block;
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 500;
  color: #334155;
}

.input-row {
  display: flex;
  gap: 8px;
}

.key-input {
  flex: 1;
  padding: 10px 12px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  font-size: 14px;
  color: #0f172a;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.key-input:focus {
  outline: none;
  border-color: #2563eb;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.toggle-vis-button {
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #fff;
  color: #475569;
  font-size: 13px;
  cursor: pointer;
  white-space: nowrap;
}

.toggle-vis-button:hover {
  background: #f8fafc;
  color: #0f172a;
}

.form-hint {
  margin: 6px 0 0;
  font-size: 12px;
  color: #64748b;
}

.feedback-banner {
  padding: 9px 12px;
  margin-bottom: 16px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.45;
}

.feedback-banner.is-success {
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  color: #166534;
}

.feedback-banner.is-error {
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #b91c1c;
}

.modal-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding-top: 8px;
}

.footer-right {
  display: flex;
  gap: 8px;
  margin-left: auto;
}

.primary-button,
.secondary-button,
.danger-button {
  padding: 8px 14px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.primary-button {
  border: 1px solid #2563eb;
  background: #2563eb;
  color: #fff;
}

.primary-button:hover:not(:disabled) {
  background: #1d4ed8;
}

.primary-button:disabled,
.secondary-button:disabled,
.danger-button:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.secondary-button {
  border: 1px solid #cbd5e1;
  background: #fff;
  color: #334155;
}

.secondary-button:hover:not(:disabled) {
  background: #f8fafc;
}

.danger-button {
  border: 1px solid #fecaca;
  background: #fff;
  color: #dc2626;
}

.danger-button:hover:not(:disabled) {
  background: #fef2f2;
}

.modal-fade-enter-active,
.modal-fade-leave-active {
  transition: opacity 0.18s ease;
}

.modal-fade-enter-active .modal-card,
.modal-fade-leave-active .modal-card {
  transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.18s ease;
}

.modal-fade-enter-from,
.modal-fade-leave-to {
  opacity: 0;
}

.modal-fade-enter-from .modal-card,
.modal-fade-leave-to .modal-card {
  opacity: 0;
  transform: translateY(8px) scale(0.98);
}

.soft-fade-enter-active,
.soft-fade-leave-active {
  transition: opacity 0.16s ease;
}

.soft-fade-enter-from,
.soft-fade-leave-to {
  opacity: 0;
}
</style>
