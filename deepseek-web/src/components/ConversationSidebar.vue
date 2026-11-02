<script setup>
defineProps({
  conversations: { type: Array, default: () => [] },
  activeId: { type: Number, default: null }
})
const emit = defineEmits(['create', 'select', 'delete', 'rename'])
</script>

<template>
  <aside class="sidebar">
    <div class="brand">DeepSeek Clone</div>
    <button class="create-button" @click="emit('create')">＋ 新建对话</button>
    <div class="section-label">历史对话</div>
    <div class="conversation-list">
      <div
        v-for="item in conversations"
        :key="item.id"
        class="conversation"
        :class="{ active: item.id === activeId }"
      >
        <button class="conversation-title" :title="item.title" @click="emit('select', item.id)">
          {{ item.title }}
        </button>
        <button class="icon-button" title="重命名" @click="emit('rename', item.id)">✎</button>
        <button class="icon-button delete-button" title="删除" @click="emit('delete', item.id)">×</button>
      </div>
      <div v-if="conversations.length === 0" class="empty">暂无历史会话</div>
    </div>
  </aside>
</template>

<style scoped>
.sidebar { width: 260px; flex: 0 0 260px; display: flex; flex-direction: column; min-height: 0; padding: 20px 12px; background: #f5f6f8; border-right: 1px solid #e5e7eb; }
.brand { font-size: 18px; font-weight: 700; color: #1f2937; padding: 4px 10px 22px; }
.create-button { width: 100%; border: 1px solid #cbd5e1; border-radius: 10px; background: #fff; padding: 12px; text-align: left; cursor: pointer; color: #1f2937; font-size: 14px; }
.create-button:hover { background: #eff6ff; }
.section-label { font-size: 12px; color: #64748b; padding: 22px 10px 10px; }
.conversation-list { overflow-y: auto; min-height: 0; }
.conversation { display: flex; align-items: center; border-radius: 9px; margin-bottom: 4px; }
.conversation:hover { background: #e8edf4; }
.conversation.active { background: #dbeafe; }
.conversation-title { flex: 1; min-width: 0; text-align: left; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; border: 0; background: transparent; padding: 11px 8px; cursor: pointer; color: #334155; font-size: 14px; }
.icon-button { border: 0; background: transparent; color: #64748b; padding: 6px; cursor: pointer; }
.icon-button:hover { color: #1d4ed8; }
.delete-button:hover { color: #dc2626; }
.empty { padding: 12px 10px; color: #94a3b8; font-size: 13px; }
@media (max-width: 640px) { .sidebar { width: 150px; flex-basis: 150px; padding: 12px 6px; } .brand { font-size: 14px; } .conversation-title { font-size: 12px; } }
</style>
