<script setup>
defineProps({
  conversations: { type: Array, default: () => [] },
  activeId: { type: Number, default: null },
  activeView: { type: String, default: 'chat' }
})
const emit = defineEmits(['create', 'select', 'delete', 'rename', 'pin', 'open-knowledge'])
</script>

<template>
  <aside class="sidebar">
    <div class="brand">DeepSeek Clone</div>
    <button class="create-button" @click="emit('create')">＋ 新建对话</button>
    <button
      type="button"
      class="knowledge-button"
      :class="{ active: activeView === 'knowledge' }"
      @click="emit('open-knowledge')"
    >
      知识库管理
    </button>
    <div class="section-label">历史对话</div>
    <TransitionGroup name="conv-list" tag="div" class="conversation-list">
      <div
        v-for="item in conversations"
        :key="item.id"
        class="conversation"
        :class="{ active: item.id === activeId, pinned: Boolean(item.pinned) }"
      >
        <button class="conversation-title" :title="item.title" @click="emit('select', item.id)">
          <span v-if="item.pinned" class="pin-badge" title="已置顶">置顶</span>
          <span :key="item.title" class="title-text">{{ item.title }}</span>
        </button>
        <button
          class="icon-button pin-button"
          :class="{ pinned: Boolean(item.pinned) }"
          :title="item.pinned ? '取消置顶' : '置顶对话'"
          @click="emit('pin', item.id, !item.pinned)"
        >
          {{ item.pinned ? '★' : '☆' }}
        </button>
        <button class="icon-button" title="重命名" @click="emit('rename', item.id)">✎</button>
        <button class="icon-button delete-button" title="删除" @click="emit('delete', item.id)">×</button>
      </div>
      <div v-if="conversations.length === 0" key="empty" class="empty">暂无历史会话</div>
    </TransitionGroup>
  </aside>
</template>

<style scoped>
.sidebar { width: 260px; flex: 0 0 260px; display: flex; flex-direction: column; min-height: 0; padding: 20px 12px; background: #f5f6f8; border-right: 1px solid #e5e7eb; }
.brand { font-size: 18px; font-weight: 700; color: #1f2937; padding: 4px 10px 22px; }
.create-button { width: 100%; border: 1px solid #cbd5e1; border-radius: 10px; background: #fff; padding: 12px; text-align: left; cursor: pointer; color: #1f2937; font-size: 14px; transition: background-color 0.16s ease, border-color 0.16s ease, transform 0.12s ease; }
.create-button:hover { background: #eff6ff; border-color: #93c5fd; }
.create-button:active { transform: scale(0.98); }
.knowledge-button { width: 100%; margin-top: 8px; border: 1px solid #cbd5e1; border-radius: 10px; background: #fff; padding: 11px 12px; text-align: left; cursor: pointer; color: #334155; font-size: 14px; transition: background-color 0.16s ease, border-color 0.16s ease, color 0.16s ease, transform 0.12s ease; }
.knowledge-button:hover { background: #eff6ff; border-color: #93c5fd; color: #1d4ed8; }
.knowledge-button.active { background: #dbeafe; border-color: #93c5fd; color: #1e3a8a; font-weight: 600; }
.knowledge-button:active { transform: scale(0.98); }
.section-label { font-size: 12px; color: #64748b; padding: 22px 10px 10px; }
.conversation-list { overflow-y: auto; min-height: 0; position: relative; }
.conversation { position: relative; display: flex; align-items: center; border-radius: 9px; margin-bottom: 4px; transition: background-color 0.16s ease; }
.conversation::before { content: ''; position: absolute; left: 2px; top: 8px; bottom: 8px; width: 3px; border-radius: 999px; background: #2563eb; transform: scaleY(0); opacity: 0; transition: transform 0.18s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.18s ease; }
.conversation:hover { background: #e8edf4; }
.conversation.active { background: #dbeafe; }
.conversation.active::before { transform: scaleY(1); opacity: 1; }
.conversation-title { flex: 1; min-width: 0; display: flex; align-items: center; gap: 5px; text-align: left; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; border: 0; background: transparent; padding: 11px 6px 11px 12px; cursor: pointer; color: #334155; font-size: 14px; transition: color 0.16s ease; }
.conversation.active .conversation-title { color: #1e3a8a; font-weight: 500; }
.pin-badge { flex-shrink: 0; padding: 1px 5px; border-radius: 4px; background: #eff6ff; color: #2563eb; font-size: 10px; font-weight: 600; line-height: 1.4; }
.title-text { display: inline-block; min-width: 0; flex: 1; overflow: hidden; text-overflow: ellipsis; vertical-align: bottom; animation: title-fade 0.2s ease-out; }
.icon-button { border: 0; background: transparent; color: #64748b; padding: 5px; cursor: pointer; opacity: 0; transition: color 0.15s ease, opacity 0.15s ease, transform 0.12s ease; }
.conversation:hover .icon-button, .conversation.active .icon-button, .icon-button.pinned { opacity: 1; }
.pin-button.pinned { color: #2563eb; }
.icon-button:hover { color: #1d4ed8; }
.icon-button:active { transform: scale(0.9); }
.delete-button:hover { color: #dc2626; }
.empty { padding: 12px 10px; color: #94a3b8; font-size: 13px; }

.conv-list-enter-active, .conv-list-leave-active { transition: opacity 0.18s ease, transform 0.18s cubic-bezier(0.22, 1, 0.36, 1); }
.conv-list-enter-from { opacity: 0; transform: translateX(-6px); }
.conv-list-leave-to { opacity: 0; transform: translateX(-6px); }
.conv-list-move { transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1); }

@keyframes title-fade {
  from { opacity: 0.35; transform: translateY(2px); }
  to { opacity: 1; transform: translateY(0); }
}
@media (max-width: 640px) { .sidebar { width: 150px; flex-basis: 150px; padding: 12px 6px; } .brand { font-size: 14px; } .conversation-title { font-size: 12px; } }
</style>
