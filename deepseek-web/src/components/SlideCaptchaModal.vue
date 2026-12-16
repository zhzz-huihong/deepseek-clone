<script setup>
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { getSlideCaptcha, verifySlideCaptcha } from '../api/auth'

const props = defineProps({
  open: {
    type: Boolean,
    default: false,
  },
})

const emit = defineEmits(['close', 'verified'])

const loading = ref(false)
const verifying = ref(false)
const challenge = ref(null)
const sliderX = ref(0)
const dragging = ref(false)
const status = ref('idle') // idle | success | error
const message = ref('')

let startClientX = 0
let dragStartTime = 0
let trackPoints = []
let refreshTimer = null

const maxSliderX = computed(() => {
  if (!challenge.value) return 256
  return Math.max(1, challenge.value.bgWidth - challenge.value.pieceWidth)
})

const thumbWidth = 44

const trackMaxOffset = computed(() => {
  const trackWidth = challenge.value?.bgWidth || 310
  return Math.max(1, trackWidth - thumbWidth)
})

const thumbLeft = computed(() => {
  const ratio = sliderX.value / maxSliderX.value
  return Math.round(ratio * trackMaxOffset.value)
})

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      loadChallenge()
    } else {
      cleanupDrag()
      clearRefreshTimer()
    }
  }
)

onBeforeUnmount(() => {
  cleanupDrag()
  clearRefreshTimer()
})

function clearRefreshTimer() {
  if (refreshTimer) {
    clearTimeout(refreshTimer)
    refreshTimer = null
  }
}

async function loadChallenge() {
  clearRefreshTimer()
  loading.value = true
  verifying.value = false
  status.value = 'idle'
  message.value = ''
  sliderX.value = 0

  try {
    challenge.value = await getSlideCaptcha()
  } catch (e) {
    status.value = 'error'
    message.value = e.message || '加载验证码失败，请点击刷新'
  } finally {
    loading.value = false
  }
}

function handlePointerDown(event) {
  if (loading.value || verifying.value || !challenge.value || status.value === 'success') {
    return
  }
  event.preventDefault()
  dragging.value = true
  status.value = 'idle'
  message.value = ''
  startClientX = event.clientX
  dragStartTime = performance.now()
  trackPoints = [{ x: 0, y: Math.round(event.clientY), t: 0 }]

  window.addEventListener('pointermove', handlePointerMove)
  window.addEventListener('pointerup', handlePointerUp)
  window.addEventListener('pointercancel', handlePointerUp)
}

function handlePointerMove(event) {
  if (!dragging.value) return
  const rawDelta = event.clientX - startClientX
  const clampedThumb = Math.max(0, Math.min(trackMaxOffset.value, rawDelta))
  const mappedX = (clampedThumb / trackMaxOffset.value) * maxSliderX.value
  sliderX.value = Math.round(mappedX)

  if (trackPoints.length < 120) {
    trackPoints.push({
      x: sliderX.value,
      y: Math.round(event.clientY),
      t: Math.round(performance.now() - dragStartTime),
    })
  }
}

async function handlePointerUp() {
  if (!dragging.value) return
  dragging.value = false
  cleanupDrag()

  if (!challenge.value) return
  const durationMs = Math.round(performance.now() - dragStartTime)
  const submittedX = sliderX.value

  if (submittedX < 5) {
    sliderX.value = 0
    return
  }

  verifying.value = true
  try {
    const result = await verifySlideCaptcha({
      captchaId: challenge.value.captchaId,
      x: submittedX,
      durationMs,
      track: trackPoints,
    })

    status.value = 'success'
    message.value = '验证通过'
    clearRefreshTimer()
    refreshTimer = setTimeout(() => {
      emit('verified', result.captchaToken)
    }, 260)
  } catch (e) {
    status.value = 'error'
    message.value = e.message || '拼图未对齐，请重试'
    clearRefreshTimer()
    refreshTimer = setTimeout(() => {
      loadChallenge()
    }, 650)
  } finally {
    verifying.value = false
  }
}

function cleanupDrag() {
  dragging.value = false
  window.removeEventListener('pointermove', handlePointerMove)
  window.removeEventListener('pointerup', handlePointerUp)
  window.removeEventListener('pointercancel', handlePointerUp)
}

function closeModal() {
  if (verifying.value) return
  emit('close')
}
</script>

<template>
  <Transition name="modal-fade">
    <div v-if="open" class="captcha-backdrop" @click.self="closeModal">
      <div
        class="captcha-card"
        :class="{ 'is-shake': status === 'error' }"
        role="dialog"
        aria-modal="true"
        aria-labelledby="slide-captcha-title"
      >
        <div class="captcha-header">
          <span id="slide-captcha-title" class="captcha-title">请完成安全验证</span>
          <div class="captcha-tools">
            <button
              type="button"
              class="icon-btn"
              title="换一张"
              :disabled="loading || verifying"
              @click="loadChallenge"
            >
              ↻
            </button>
            <button
              type="button"
              class="icon-btn"
              title="关闭"
              :disabled="verifying"
              @click="closeModal"
            >
              ✕
            </button>
          </div>
        </div>

        <div
          class="puzzle-stage"
          :style="{
            width: `${challenge?.bgWidth || 310}px`,
            height: `${challenge?.bgHeight || 155}px`,
          }"
        >
          <div v-if="loading && !challenge" class="stage-loading">加载拼图中…</div>
          <template v-else-if="challenge">
            <img
              :src="challenge.bgImage"
              alt="安全验证背景"
              class="puzzle-bg"
              draggable="false"
            />
            <img
              :src="challenge.pieceImage"
              alt="拼图滑块"
              class="puzzle-piece"
              draggable="false"
              :style="{
                width: `${challenge.pieceWidth}px`,
                height: `${challenge.pieceHeight}px`,
                top: `${challenge.y}px`,
                left: `${sliderX}px`,
              }"
            />
          </template>

          <Transition name="soft-fade">
            <div
              v-if="message"
              class="stage-banner"
              :class="status === 'success' ? 'is-success' : 'is-error'"
            >
              {{ message }}
            </div>
          </Transition>
        </div>

        <div
          class="slider-track"
          :class="{
            'is-dragging': dragging,
            'is-success': status === 'success',
            'is-error': status === 'error',
          }"
          :style="{ width: `${challenge?.bgWidth || 310}px` }"
        >
          <div
            class="slider-fill"
            :style="{ width: `${thumbLeft + thumbWidth / 2}px` }"
          />
          <span v-if="!dragging && sliderX === 0" class="slider-hint">
            向右拖动滑块填充拼图
          </span>
          <div
            class="slider-thumb"
            :style="{ left: `${thumbLeft}px` }"
            @pointerdown="handlePointerDown"
          >
            {{ status === 'success' ? '✓' : '→' }}
          </div>
        </div>
      </div>
    </div>
  </Transition>
</template>

<style scoped>
.captcha-backdrop {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(2px);
}

.captcha-card {
  padding: 18px 20px 20px;
  border-radius: 14px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  box-shadow: 0 20px 48px rgba(15, 23, 42, 0.18);
  user-select: none;
}

.captcha-card.is-shake {
  animation: captcha-shake 0.34s ease;
}

@keyframes captcha-shake {
  0%, 100% { transform: translateX(0); }
  20%, 60% { transform: translateX(-6px); }
  40%, 80% { transform: translateX(6px); }
}

.captcha-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.captcha-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}

.captcha-tools {
  display: flex;
  gap: 4px;
}

.icon-btn {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: #64748b;
  font-size: 15px;
  cursor: pointer;
}

.icon-btn:hover:not(:disabled) {
  background: #f1f5f9;
  color: #0f172a;
}

.puzzle-stage {
  position: relative;
  overflow: hidden;
  border-radius: 8px;
  background: #f1f5f9;
}

.stage-loading {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  font-size: 13px;
  color: #64748b;
}

.puzzle-bg {
  display: block;
  width: 100%;
  height: 100%;
  pointer-events: none;
}

.puzzle-piece {
  position: absolute;
  pointer-events: none;
  filter: drop-shadow(0 2px 6px rgba(15, 23, 42, 0.38));
}

.stage-banner {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 6px 10px;
  font-size: 12px;
  font-weight: 500;
  text-align: center;
  color: #ffffff;
}

.stage-banner.is-success {
  background: rgba(22, 163, 74, 0.9);
}

.stage-banner.is-error {
  background: rgba(220, 38, 38, 0.9);
}

.slider-track {
  position: relative;
  height: 40px;
  margin-top: 14px;
  border-radius: 8px;
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}

.slider-fill {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  background: rgba(37, 99, 235, 0.14);
  pointer-events: none;
}

.slider-track.is-success {
  border-color: #16a34a;
}

.slider-track.is-success .slider-fill {
  background: rgba(22, 163, 74, 0.18);
}

.slider-track.is-error {
  border-color: #dc2626;
}

.slider-track.is-error .slider-fill {
  background: rgba(220, 38, 38, 0.16);
}

.slider-hint {
  font-size: 12px;
  color: #64748b;
  pointer-events: none;
}

.slider-thumb {
  position: absolute;
  top: -1px;
  width: 44px;
  height: 40px;
  border-radius: 7px;
  background: #ffffff;
  border: 1px solid #cbd5e1;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.1);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  font-weight: 600;
  color: #334155;
  cursor: grab;
  touch-action: none;
}

.slider-track.is-dragging .slider-thumb {
  cursor: grabbing;
  background: #2563eb;
  border-color: #2563eb;
  color: #ffffff;
}

.slider-track.is-success .slider-thumb {
  background: #16a34a;
  border-color: #16a34a;
  color: #ffffff;
}

.slider-track.is-error .slider-thumb {
  background: #dc2626;
  border-color: #dc2626;
  color: #ffffff;
}

.modal-fade-enter-active,
.modal-fade-leave-active {
  transition: opacity 0.18s ease;
}

.modal-fade-enter-active .captcha-card,
.modal-fade-leave-active .captcha-card {
  transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.18s ease;
}

.modal-fade-enter-from,
.modal-fade-leave-to {
  opacity: 0;
}

.modal-fade-enter-from .captcha-card,
.modal-fade-leave-to .captcha-card {
  opacity: 0;
  transform: translateY(8px) scale(0.98);
}

.soft-fade-enter-active,
.soft-fade-leave-active {
  transition: opacity 0.15s ease;
}

.soft-fade-enter-from,
.soft-fade-leave-to {
  opacity: 0;
}
</style>
