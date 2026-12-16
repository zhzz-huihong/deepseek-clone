
<script setup>
import { ref, watch, onBeforeUnmount } from 'vue'
import { login, register } from '../api/auth'
import SlideCaptchaModal from './SlideCaptchaModal.vue'

const emit = defineEmits(['login-success'])

const mode = ref('login')
const username = ref('')
const password = ref('')
const loading = ref(false)
const error = ref('')
const cooldownSeconds = ref(0)
const captchaRequired = ref(false)
const captchaModalOpen = ref(false)
let cooldownTimer = null

watch(username, () => {
  captchaRequired.value = false
})

function startCooldown(seconds) {
  stopCooldown()
  if (!seconds || seconds <= 0) return
  cooldownSeconds.value = Math.ceil(seconds)
  cooldownTimer = setInterval(() => {
    if (cooldownSeconds.value <= 1) {
      stopCooldown()
    } else {
      cooldownSeconds.value -= 1
    }
  }, 1000)
}

function stopCooldown() {
  if (cooldownTimer) {
    clearInterval(cooldownTimer)
    cooldownTimer = null
  }
  cooldownSeconds.value = 0
}

onBeforeUnmount(stopCooldown)

async function doLogin(captchaToken = null) {
  loading.value = true
  error.value = ''

  try {
    const result = await login(
      username.value.trim(),
      password.value,
      captchaToken
    )

    captchaRequired.value = false
    emit('login-success', result)
  } catch (e) {
    error.value = e.message || '操作失败'
    if (e.status === 429 && e.retryAfterSeconds) {
      startCooldown(e.retryAfterSeconds)
    } else if (e.status === 428 || e.captchaRequired) {
      captchaRequired.value = true
      if (e.status === 428) {
        captchaModalOpen.value = true
      }
    }
  } finally {
    loading.value = false
  }
}

async function submit() {
  if (loading.value || cooldownSeconds.value > 0) return
  error.value = ''

  if (!username.value.trim() || !password.value) {
    error.value = '请输入用户名和密码'
    return
  }

  if (mode.value === 'register') {
    loading.value = true
    try {
      await register(username.value.trim(), password.value)
      mode.value = 'login'
      password.value = ''
      captchaRequired.value = false
      error.value = '注册成功，请登录'
    } catch (e) {
      error.value = e.message || '操作失败'
      if (e.status === 429 && e.retryAfterSeconds) {
        startCooldown(e.retryAfterSeconds)
      }
    } finally {
      loading.value = false
    }
    return
  }

  // 连续失败达到阈值后，先弹出滑动拼图验证再提交登录
  if (captchaRequired.value) {
    captchaModalOpen.value = true
    return
  }

  await doLogin(null)
}

function handleCaptchaVerified(captchaToken) {
  captchaModalOpen.value = false
  doLogin(captchaToken)
}
</script>

<template>
  <div class="auth-page">
    <form class="auth-card" @submit.prevent="submit">
      <h2>DeepSeek Clone</h2>
      <p>{{ mode === 'login' ? '登录账号' : '创建账号' }}</p>

      <input
        v-model="username"
        placeholder="用户名"
        autocomplete="username"
      />

      <input
        v-model="password"
        type="password"
        placeholder="密码"
        :autocomplete="
          mode === 'login'
            ? 'current-password'
            : 'new-password'
        "
      />

      <p v-if="error" class="auth-message">{{ error }}</p>

      <button type="submit" :disabled="loading || cooldownSeconds > 0">
        {{
          loading
            ? '处理中...'
            : cooldownSeconds > 0
              ? `请等待 ${cooldownSeconds}s`
              : mode === 'login'
                ? '登录'
                : '注册'
        }}
      </button>

      <button
        type="button"
        class="auth-switch"
        @click="
          mode = mode === 'login' ? 'register' : 'login';
          captchaRequired = false;
          error = ''
        "
      >
        {{ mode === 'login' ? '没有账号？注册' : '已有账号？登录' }}
      </button>
    </form>

    <SlideCaptchaModal
      :open="captchaModalOpen"
      @close="captchaModalOpen = false"
      @verified="handleCaptchaVerified"
    />
  </div>
</template>

<style scoped>
.auth-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  background: #f6f7fb;
}
.auth-card {
  width: min(360px, 90vw);
  padding: 32px;
  background: white;
  border-radius: 14px;
  box-shadow: 0 8px 30px #00000012;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.auth-card h2 { margin: 0; }
.auth-card p { margin: 0; color: #666; }
.auth-card input {
  padding: 12px;
  border: 1px solid #ddd;
  border-radius: 8px;
}
.auth-card button {
  padding: 12px;
  border: 0;
  border-radius: 8px;
  background: #2563eb;
  color: white;
  cursor: pointer;
}
.auth-card button:disabled { opacity: .6; }
.auth-card .auth-switch {
  background: transparent;
  color: #2563eb;
}
.auth-card .auth-message {
  color: #c2410c;
  font-size: 13px;
}
</style>
