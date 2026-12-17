<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import {
  listKnowledgeDocuments,
  uploadKnowledgeDocument,
  processKnowledgeDocument,
  getKnowledgeDocumentChunks,
  indexKnowledgeDocument,
  deleteKnowledgeDocument,
} from '../api/knowledge.js'

const props = defineProps({
  embeddingConfigured: {
    type: Boolean,
    default: false,
  },
})

const emit = defineEmits(['open-embedding-settings', 'back-to-chat'])

const MAX_FILE_SIZE = 20 * 1024 * 1024

const documents = ref([])
const loadingList = ref(false)
const uploading = ref(false)
const dragOver = ref(false)
const autoPipeline = ref(true)
const feedback = ref({ type: '', text: '' })
const busyActions = ref({}) // { [docId]: 'processing' | 'indexing' | 'deleting' }
const fileInput = ref(null)

// 分块预览弹窗状态
const chunkModalOpen = ref(false)
const chunkModalDoc = ref(null)
const chunkList = ref([])
const loadingChunks = ref(false)
const chunkError = ref('')

let pollTimer = null

const stats = computed(() => {
  const total = documents.value.length
  const indexed = documents.value.filter((d) => d.status === 'INDEXED').length
  const pending = documents.value.filter(
    (d) => d.status === 'UPLOADED' || d.status === 'READY' || d.status === 'PROCESSING'
  ).length
  return { total, indexed, pending }
})

const STATUS_META = {
  UPLOADED: { label: '已上传 · 待分块', cls: 'status-uploaded' },
  PROCESSING: { label: '解析分块中…', cls: 'status-processing' },
  READY: { label: '已分块 · 待索引', cls: 'status-ready' },
  INDEXED: { label: '已索引 · 可问答', cls: 'status-indexed' },
  FAILED: { label: '处理失败', cls: 'status-failed' },
  DELETING: { label: '删除中…', cls: 'status-deleting' },
}

function getStatusMeta(status) {
  return STATUS_META[status] || { label: status || '未知', cls: 'status-uploaded' }
}

function formatSize(bytes) {
  if (bytes == null || bytes < 0) return '-'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

function formatTime(value) {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value).replace('T', ' ').slice(0, 19)
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(
    date.getHours()
  )}:${pad(date.getMinutes())}`
}

function setFeedback(type, text) {
  feedback.value = { type, text }
}

function setBusy(docId, action) {
  if (!action) {
    const next = { ...busyActions.value }
    delete next[docId]
    busyActions.value = next
  } else {
    busyActions.value = { ...busyActions.value, [docId]: action }
  }
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function syncPolling() {
  const hasTransient = documents.value.some(
    (d) => d.status === 'PROCESSING' || d.status === 'DELETING'
  )
  if (hasTransient && !pollTimer) {
    pollTimer = setInterval(() => {
      loadDocuments({ silent: true })
    }, 3000)
  } else if (!hasTransient && pollTimer) {
    stopPolling()
  }
}

async function loadDocuments({ silent = false } = {}) {
  if (!silent) {
    loadingList.value = true
  }
  try {
    documents.value = await listKnowledgeDocuments()
    syncPolling()
  } catch (e) {
    if (!silent) {
      setFeedback('error', e.message || '加载文档列表失败')
    }
  } finally {
    if (!silent) {
      loadingList.value = false
    }
  }
}

function triggerFileSelect() {
  if (uploading.value) return
  fileInput.value?.click()
}

function handleFileChange(event) {
  const file = event.target?.files?.[0]
  if (event.target) event.target.value = ''
  if (file) {
    handleUploadFile(file)
  }
}

function handleDrop(event) {
  dragOver.value = false
  if (uploading.value) return
  const file = event.dataTransfer?.files?.[0]
  if (file) {
    handleUploadFile(file)
  }
}

async function handleUploadFile(file) {
  const name = file.name || ''
  if (!name.toLowerCase().endsWith('.pdf')) {
    setFeedback('error', '目前仅支持上传 PDF 格式文档（.pdf）')
    return
  }
  if (file.size <= 0) {
    setFeedback('error', '不能上传空文件')
    return
  }
  if (file.size > MAX_FILE_SIZE) {
    setFeedback('error', '单个 PDF 文件大小不能超过 20 MB')
    return
  }

  uploading.value = true
  setFeedback('', '')

  try {
    const doc = await uploadKnowledgeDocument(file)
    await loadDocuments({ silent: true })

    if (!autoPipeline.value) {
      setFeedback('success', `已上传「${doc.filename}」，可点击「解析分块」继续处理`)
      return
    }

    // 自动解析分块
    setBusy(doc.id, 'processing')
    const processed = await processKnowledgeDocument(doc.id)
    await loadDocuments({ silent: true })
    setBusy(doc.id, null)

    if (!props.embeddingConfigured) {
      setFeedback(
        'success',
        `「${doc.filename}」已完成解析（共 ${processed.chunkCount} 个分块）。配置向量模型 API Key 后即可点击「建立索引」。`
      )
      return
    }

    // 若已配置向量模型 Key，自动建立索引
    setBusy(doc.id, 'indexing')
    const indexed = await indexKnowledgeDocument(doc.id)
    await loadDocuments({ silent: true })
    setBusy(doc.id, null)
    const count = indexed?.vectorCount ?? processed.chunkCount
    setFeedback(
      'success',
      `「${doc.filename}」已上传、分块并建立向量索引（共 ${count} 条向量），现在可在对话中开启「知识库问答」！`
    )
  } catch (e) {
    await loadDocuments({ silent: true })
    if (e.status === 428) {
      setFeedback('error', e.message || '请先配置向量模型 API Key 后再建立索引')
      emit('open-embedding-settings')
    } else {
      setFeedback('error', e.message || '处理文档失败')
    }
  } finally {
    uploading.value = false
    busyActions.value = {}
  }
}

async function handleProcess(doc) {
  if (busyActions.value[doc.id]) return
  setBusy(doc.id, 'processing')
  setFeedback('', '')
  try {
    const result = await processKnowledgeDocument(doc.id)
    await loadDocuments({ silent: true })
    setFeedback('success', `「${doc.filename}」解析完成，共切分 ${result.chunkCount} 个分块`)
  } catch (e) {
    setFeedback('error', e.message || '解析分块失败')
    await loadDocuments({ silent: true })
  } finally {
    setBusy(doc.id, null)
  }
}

async function handleIndex(doc) {
  if (busyActions.value[doc.id]) return
  if (!props.embeddingConfigured) {
    setFeedback('error', '建立向量索引前，请先在右上角「API 设置」中配置您的向量模型（Embedding）API Key')
    emit('open-embedding-settings')
    return
  }

  setBusy(doc.id, 'indexing')
  setFeedback('', '')
  try {
    const result = await indexKnowledgeDocument(doc.id)
    await loadDocuments({ silent: true })
    const count = result?.vectorCount ?? 0
    setFeedback('success', `「${doc.filename}」已建立向量索引（共 ${count} 条向量）`)
  } catch (e) {
    if (e.status === 428) {
      setFeedback('error', e.message || '请先配置向量模型 API Key')
      emit('open-embedding-settings')
    } else {
      setFeedback('error', e.message || '建立向量索引失败')
    }
    await loadDocuments({ silent: true })
  } finally {
    setBusy(doc.id, null)
  }
}

async function handleViewChunks(doc) {
  chunkModalDoc.value = doc
  chunkModalOpen.value = true
  loadingChunks.value = true
  chunkError.value = ''
  chunkList.value = []

  try {
    chunkList.value = await getKnowledgeDocumentChunks(doc.id)
  } catch (e) {
    chunkError.value = e.message || '加载分块内容失败'
  } finally {
    loadingChunks.value = false
  }
}

async function handleDelete(doc) {
  if (busyActions.value[doc.id]) return
  if (!window.confirm(`确定删除文档「${doc.filename}」及其分块和向量索引吗？`)) {
    return
  }

  setBusy(doc.id, 'deleting')
  setFeedback('', '')
  try {
    await deleteKnowledgeDocument(doc.id)
    setFeedback('success', `已提交删除「${doc.filename}」，后台正在清理文件与向量索引`)
    await loadDocuments({ silent: true })
  } catch (e) {
    setFeedback('error', e.message || '删除文档失败')
  } finally {
    setBusy(doc.id, null)
  }
}

onMounted(() => {
  loadDocuments()
})

onBeforeUnmount(() => {
  stopPolling()
})
</script>

<template>
  <div class="kb-page">
    <div class="kb-container">
      <div class="kb-top-bar">
        <div>
          <h3 class="kb-heading">知识库管理</h3>
          <p class="kb-desc">
            上传 PDF 文档并完成「解析分块 → 建立向量索引」后，即可在对话中开启「知识库问答」进行 RAG 检索。
          </p>
        </div>
        <div class="kb-top-actions">
          <button
            type="button"
            class="kb-btn-secondary"
            :disabled="loadingList"
            @click="loadDocuments()"
          >
            {{ loadingList ? '刷新中…' : '刷新列表' }}
          </button>
          <button
            type="button"
            class="kb-btn-primary"
            @click="emit('back-to-chat')"
          >
            返回对话
          </button>
        </div>
      </div>

      <Transition name="soft-fade">
        <div v-if="!embeddingConfigured" class="kb-warn-banner">
          <span>
            尚未配置向量模型（Embedding）API Key：您仍可上传并解析 PDF，但「建立索引」和「知识库问答」需要先配置向量模型 Key。
          </span>
          <button
            type="button"
            class="kb-warn-btn"
            @click="emit('open-embedding-settings')"
          >
            去配置
          </button>
        </div>
      </Transition>

      <div class="kb-stats">
        <div class="stat-card">
          <span class="stat-num">{{ stats.total }}</span>
          <span class="stat-label">文档总数</span>
        </div>
        <div class="stat-card">
          <span class="stat-num is-green">{{ stats.indexed }}</span>
          <span class="stat-label">已索引（可问答）</span>
        </div>
        <div class="stat-card">
          <span class="stat-num is-amber">{{ stats.pending }}</span>
          <span class="stat-label">待处理</span>
        </div>
      </div>

      <div
        class="upload-zone"
        :class="{ 'is-dragover': dragOver, 'is-uploading': uploading }"
        @click="triggerFileSelect"
        @dragover.prevent="dragOver = true"
        @dragleave.prevent="dragOver = false"
        @drop.prevent="handleDrop"
      >
        <input
          ref="fileInput"
          type="file"
          accept=".pdf,application/pdf"
          class="hidden-input"
          @change="handleFileChange"
        />
        <div class="upload-title">
          {{ uploading ? '正在上传并处理文档，请稍候…' : '点击选择或拖拽 PDF 文件到此处上传' }}
        </div>
        <div class="upload-sub">
          仅支持 .pdf 格式，单文件最大 20 MB
        </div>
        <label class="auto-pipeline-toggle" @click.stop>
          <input v-model="autoPipeline" type="checkbox" :disabled="uploading" />
          <span>
            {{
              embeddingConfigured
                ? '上传后自动解析分块并建立向量索引'
                : '上传后自动解析分块'
            }}
          </span>
        </label>
      </div>

      <Transition name="soft-fade">
        <div
          v-if="feedback.text"
          class="kb-feedback"
          :class="feedback.type === 'success' ? 'is-success' : 'is-error'"
        >
          <span>{{ feedback.text }}</span>
          <button type="button" class="feedback-close" @click="feedback.text = ''">✕</button>
        </div>
      </Transition>

      <div class="doc-section">
        <div class="section-header">
          <span>我的文档（{{ documents.length }}）</span>
        </div>

        <div v-if="loadingList && documents.length === 0" class="doc-empty">
          正在加载知识库文档…
        </div>

        <div v-else-if="documents.length === 0" class="doc-empty">
          还没有上传任何文档，点击上方区域上传你的第一份 PDF 吧。
        </div>

        <div v-else class="doc-list">
          <div v-for="doc in documents" :key="doc.id" class="doc-row">
            <div class="doc-main">
              <div class="doc-title-row">
                <span class="doc-name" :title="doc.filename">{{ doc.filename }}</span>
                <span class="status-pill" :class="getStatusMeta(doc.status).cls">
                  {{ getStatusMeta(doc.status).label }}
                </span>
              </div>
              <div class="doc-meta">
                <span>ID #{{ doc.id }}</span>
                <span>{{ formatSize(doc.fileSize) }}</span>
                <span>上传于 {{ formatTime(doc.createdAt) }}</span>
              </div>
            </div>

            <div class="doc-actions">
              <button
                v-if="doc.status === 'UPLOADED' || doc.status === 'FAILED'"
                type="button"
                class="action-btn is-primary"
                :disabled="Boolean(busyActions[doc.id])"
                @click="handleProcess(doc)"
              >
                {{ busyActions[doc.id] === 'processing' ? '解析中…' : '解析分块' }}
              </button>

              <button
                v-if="doc.status === 'READY'"
                type="button"
                class="action-btn is-primary"
                :disabled="Boolean(busyActions[doc.id])"
                @click="handleIndex(doc)"
              >
                {{ busyActions[doc.id] === 'indexing' ? '索引中…' : '建立索引' }}
              </button>

              <button
                v-if="doc.status === 'READY' || doc.status === 'INDEXED'"
                type="button"
                class="action-btn"
                :disabled="Boolean(busyActions[doc.id])"
                @click="handleViewChunks(doc)"
              >
                查看分块
              </button>

              <button
                v-if="doc.status !== 'DELETING'"
                type="button"
                class="action-btn is-danger"
                :disabled="Boolean(busyActions[doc.id])"
                @click="handleDelete(doc)"
              >
                {{ busyActions[doc.id] === 'deleting' ? '删除中…' : '删除' }}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <Transition name="modal-fade">
      <div
        v-if="chunkModalOpen"
        class="chunk-backdrop"
        @click.self="chunkModalOpen = false"
      >
        <div class="chunk-modal" role="dialog" aria-modal="true">
          <div class="chunk-modal-header">
            <div>
              <h4 class="chunk-modal-title">
                文档分块预览 · {{ chunkModalDoc?.filename }}
              </h4>
              <p class="chunk-modal-sub">
                共 {{ chunkList.length }} 个文本分块
              </p>
            </div>
            <button
              type="button"
              class="chunk-close-btn"
              @click="chunkModalOpen = false"
            >
              ✕
            </button>
          </div>

          <div class="chunk-modal-body">
            <div v-if="loadingChunks" class="chunk-empty">正在加载分块…</div>
            <div v-else-if="chunkError" class="chunk-error">{{ chunkError }}</div>
            <div v-else-if="chunkList.length === 0" class="chunk-empty">
              该文档暂无分块数据
            </div>
            <div v-else class="chunk-cards">
              <div v-for="chunk in chunkList" :key="chunk.id" class="chunk-card">
                <div class="chunk-card-head">
                  <span class="chunk-idx">片段 #{{ chunk.chunkIndex }}</span>
                  <span class="chunk-len">{{ (chunk.content || '').length }} 字</span>
                </div>
                <div class="chunk-card-text">{{ chunk.content }}</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.kb-page {
  flex: 1;
  overflow-y: auto;
  padding: 24px 30px 40px;
  background: #f8fafc;
}

.kb-container {
  max-width: 920px;
  margin: 0 auto;
}

.kb-top-bar {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 18px;
}

.kb-heading {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  color: #0f172a;
}

.kb-desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #64748b;
  line-height: 1.5;
}

.kb-top-actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.kb-btn-primary,
.kb-btn-secondary {
  padding: 8px 14px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.kb-btn-primary {
  border: 1px solid #2563eb;
  background: #2563eb;
  color: #fff;
}

.kb-btn-primary:hover {
  background: #1d4ed8;
}

.kb-btn-secondary {
  border: 1px solid #cbd5e1;
  background: #fff;
  color: #334155;
}

.kb-btn-secondary:hover:not(:disabled) {
  background: #f1f5f9;
}

.kb-warn-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 11px 14px;
  margin-bottom: 16px;
  border-radius: 10px;
  border: 1px solid #fde68a;
  background: #fffbeb;
  color: #92400e;
  font-size: 13px;
}

.kb-warn-btn {
  padding: 5px 12px;
  border: 1px solid #d97706;
  border-radius: 6px;
  background: #d97706;
  color: #fff;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
}

.kb-warn-btn:hover {
  background: #b45309;
}

.kb-stats {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  margin-bottom: 18px;
}

.stat-card {
  padding: 14px 16px;
  border-radius: 10px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.stat-num {
  font-size: 22px;
  font-weight: 600;
  color: #0f172a;
}

.stat-num.is-green {
  color: #16a34a;
}

.stat-num.is-amber {
  color: #d97706;
}

.stat-label {
  font-size: 12px;
  color: #64748b;
}

.upload-zone {
  padding: 26px 20px;
  margin-bottom: 18px;
  border: 1.5px dashed #cbd5e1;
  border-radius: 12px;
  background: #ffffff;
  text-align: center;
  cursor: pointer;
  transition: border-color 0.16s ease, background-color 0.16s ease;
}

.upload-zone:hover,
.upload-zone.is-dragover {
  border-color: #2563eb;
  background: #eff6ff;
}

.upload-zone.is-uploading {
  opacity: 0.72;
  cursor: wait;
}

.hidden-input {
  display: none;
}

.upload-title {
  font-size: 15px;
  font-weight: 600;
  color: #1e293b;
}

.upload-sub {
  margin-top: 6px;
  font-size: 12px;
  color: #64748b;
}

.auto-pipeline-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  font-size: 12px;
  color: #475569;
  cursor: pointer;
}

.kb-feedback {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 14px;
  margin-bottom: 16px;
  border-radius: 8px;
  font-size: 13px;
}

.kb-feedback.is-success {
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  color: #166534;
}

.kb-feedback.is-error {
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #b91c1c;
}

.feedback-close {
  border: none;
  background: transparent;
  color: inherit;
  cursor: pointer;
  font-size: 13px;
}

.doc-section {
  border-radius: 12px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  overflow: hidden;
}

.section-header {
  padding: 12px 16px;
  border-bottom: 1px solid #e2e8f0;
  font-size: 13px;
  font-weight: 600;
  color: #334155;
  background: #f8fafc;
}

.doc-empty {
  padding: 40px 20px;
  text-align: center;
  font-size: 13px;
  color: #64748b;
}

.doc-list {
  display: flex;
  flex-direction: column;
}

.doc-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 16px;
  border-bottom: 1px solid #f1f5f9;
}

.doc-row:last-child {
  border-bottom: none;
}

.doc-row:hover {
  background: #f8fafc;
}

.doc-main {
  min-width: 0;
  flex: 1;
}

.doc-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.doc-name {
  font-size: 14px;
  font-weight: 500;
  color: #0f172a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 420px;
}

.status-pill {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
}

.status-uploaded {
  background: #f1f5f9;
  color: #475569;
}

.status-processing {
  background: #eff6ff;
  color: #1d4ed8;
}

.status-ready {
  background: #fffbeb;
  color: #b45309;
}

.status-indexed {
  background: #f0fdf4;
  color: #15803d;
}

.status-failed {
  background: #fef2f2;
  color: #b91c1c;
}

.status-deleting {
  background: #f8fafc;
  color: #94a3b8;
}

.doc-meta {
  display: flex;
  gap: 14px;
  margin-top: 5px;
  font-size: 12px;
  color: #64748b;
}

.doc-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.action-btn {
  padding: 6px 11px;
  border-radius: 7px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #334155;
  font-size: 12px;
  cursor: pointer;
}

.action-btn:hover:not(:disabled) {
  background: #f1f5f9;
}

.action-btn.is-primary {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
}

.action-btn.is-primary:hover:not(:disabled) {
  background: #1d4ed8;
}

.action-btn.is-danger {
  border-color: #fecaca;
  color: #dc2626;
}

.action-btn.is-danger:hover:not(:disabled) {
  background: #fef2f2;
}

.action-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.chunk-backdrop {
  position: fixed;
  inset: 0;
  z-index: 1100;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(2px);
}

.chunk-modal {
  width: 100%;
  max-width: 720px;
  max-height: 82vh;
  display: flex;
  flex-direction: column;
  border-radius: 14px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  box-shadow: 0 20px 48px rgba(15, 23, 42, 0.18);
  overflow: hidden;
}

.chunk-modal-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid #e2e8f0;
}

.chunk-modal-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
}

.chunk-modal-sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: #64748b;
}

.chunk-close-btn {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: #64748b;
  font-size: 15px;
  cursor: pointer;
}

.chunk-close-btn:hover {
  background: #f1f5f9;
  color: #0f172a;
}

.chunk-modal-body {
  padding: 16px 20px 20px;
  overflow-y: auto;
}

.chunk-empty {
  padding: 32px 0;
  text-align: center;
  font-size: 13px;
  color: #64748b;
}

.chunk-error {
  padding: 12px;
  border-radius: 8px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 13px;
}

.chunk-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.chunk-card {
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
}

.chunk-card-head {
  display: flex;
  justify-content: space-between;
  margin-bottom: 6px;
  font-size: 12px;
  color: #64748b;
}

.chunk-idx {
  font-weight: 600;
  color: #2563eb;
}

.chunk-card-text {
  font-size: 13px;
  line-height: 1.65;
  color: #1e293b;
  white-space: pre-wrap;
  word-break: break-word;
}

.modal-fade-enter-active,
.modal-fade-leave-active {
  transition: opacity 0.18s ease;
}

.modal-fade-enter-from,
.modal-fade-leave-to {
  opacity: 0;
}

.soft-fade-enter-active,
.soft-fade-leave-active {
  transition: opacity 0.16s ease;
}

.soft-fade-enter-from,
.soft-fade-leave-to {
  opacity: 0;
}

@media (max-width: 720px) {
  .kb-page {
    padding: 16px;
  }

  .kb-top-bar {
    flex-direction: column;
  }

  .doc-row {
    flex-direction: column;
    align-items: flex-start;
  }

  .doc-name {
    max-width: 100%;
  }
}
</style>
