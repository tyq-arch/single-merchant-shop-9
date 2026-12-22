<script setup>
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'

import { login, phoneLogin, sendSmsCode } from '@/api/customer'
import SetPasswordDialog from '@/components/SetPasswordDialog.vue'
import { useCustomerStore } from '@/stores/customer'
import { useShopStore } from '@/stores/shop'

/**
 * B3 客户登录 —— 挑战 B。
 *
 * 支持「密码登录」与「手机号 + 验证码登录」两种方式；验证码登录未注册手机号会自动建号。
 * 登录成功后把游客期间的临时收藏 / 临时加购合并进账号（TBD-12）。
 */
const route = useRoute()
const router = useRouter()
const customerStore = useCustomerStore()
const shopStore = useShopStore()

const mode = ref('password') // password | phone
const formRef = ref()
const loading = ref(false)

const form = reactive({
  username: typeof route.query.username === 'string' ? route.query.username : '',
  password: '',
  phone: '',
  code: '',
})

const passwordRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

const phoneRules = {
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' },
  ],
  code: [{ required: true, message: '请输入验证码', trigger: 'blur' }],
}

const rules = computed(() => (mode.value === 'password' ? passwordRules : phoneRules))

// 验证码倒计时
const countdown = ref(0)
let timer = null

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

async function onSendCode() {
  const phone = form.phone.trim()
  if (!/^1[3-9]\d{9}$/.test(phone)) {
    ElMessage.error('请输入正确的手机号')
    return
  }
  try {
    const data = await sendSmsCode({ phone })
    ElMessage.success(`验证码已发送（测试环境直接展示）：${data.code}`)
    countdown.value = 60
    timer = setInterval(() => {
      countdown.value -= 1
      if (countdown.value <= 0) clearInterval(timer)
    }, 1000)
  } catch (error) {
    ElMessage.error(error.message)
  }
}

/** 仅允许站内相对路径，避免开放重定向 */
function safeRedirect(value) {
  if (typeof value !== 'string') return '/'
  if (!value.startsWith('/') || value.startsWith('//')) return '/'
  if (value.startsWith('/login') || value.startsWith('/register')) return '/'
  return value
}

const showSetPassword = ref(false)
// 设置密码弹窗关闭后是否还需要跳回 redirect
let redirectAfterSetPassword = false

async function onAfterLogin(data, { promptSetPassword = false } = {}) {
  customerStore.save(data)
  // 登录请求已带 X-Guest-Id，后端把游客临时收藏/购物车并入账号（TBD-12）
  const merged = await shopStore.mergeGuestPreselect(data.preselect_merged)
  const mergedCount = merged.favorites + merged.cart
  const baseMessage = mergedCount
    ? `登录成功，已合并 ${merged.favorites} 条收藏、${merged.cart} 件购物车商品`
    : '登录成功'

  // 自动建号账号（has_password=false）没有可用密码，引导补设，可跳过
  if (promptSetPassword && data.customer && data.customer.has_password === false) {
    ElMessage.success(baseMessage)
    redirectAfterSetPassword = true
    showSetPassword.value = true
    return
  }

  ElMessage.success(baseMessage)
  router.replace(safeRedirect(route.query.redirect))
}

function finishRedirect() {
  router.replace(safeRedirect(route.query.redirect))
}

function onPasswordSet(customer) {
  redirectAfterSetPassword = false
  if (customer) customerStore.updateCustomer(customer)
  ElMessage.success('登录密码已设置，下次可用用户名 + 密码登录')
  finishRedirect()
}

function onSetPasswordClosed() {
  if (!redirectAfterSetPassword) return
  redirectAfterSetPassword = false
  finishRedirect()
}

function onSetPasswordVisible(visible) {
  showSetPassword.value = visible
  if (!visible) onSetPasswordClosed()
}

async function onSubmit() {
  if (loading.value) return

  try {
    await formRef.value.validate()
  } catch {
    return
  }

  loading.value = true
  try {
    if (mode.value === 'password') {
      const data = await login({ username: form.username.trim(), password: form.password })
      await onAfterLogin(data)
    } else {
      const data = await phoneLogin({ phone: form.phone.trim(), code: form.code.trim() })
      await onAfterLogin(data, { promptSetPassword: true })
    }
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-page">
    <div class="auth-card">
      <header class="auth-card__head">
        <h1 class="auth-card__title">客户登录</h1>
        <p class="auth-card__subtitle">
          登录后即可下单、查看收藏、购物车与订单
        </p>
      </header>

      <div class="auth-card__tabs">
        <button
          type="button"
          :class="{ 'is-active': mode === 'password' }"
          @click="mode = 'password'"
        >
          密码登录
        </button>
        <button
          type="button"
          :class="{ 'is-active': mode === 'phone' }"
          @click="mode = 'phone'"
        >
          验证码登录
        </button>
      </div>

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        size="large"
        @submit.prevent="onSubmit"
      >
        <template v-if="mode === 'password'">
          <el-form-item label="用户名" prop="username">
            <el-input
              v-model="form.username"
              placeholder="请输入用户名"
              autocomplete="username"
            />
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              placeholder="请输入密码"
              show-password
              autocomplete="current-password"
              @keyup.enter="onSubmit"
            />
          </el-form-item>
        </template>

        <template v-else>
          <el-form-item label="手机号" prop="phone">
            <el-input
              v-model="form.phone"
              placeholder="请输入手机号"
              maxlength="11"
              autocomplete="tel"
            />
          </el-form-item>

          <el-form-item label="验证码" prop="code">
            <div class="auth-card__code">
              <el-input
                v-model="form.code"
                placeholder="请输入验证码"
                maxlength="6"
                @keyup.enter="onSubmit"
              />
              <el-button :disabled="countdown > 0" @click="onSendCode">
                {{ countdown > 0 ? `${countdown}s` : '发送验证码' }}
              </el-button>
            </div>
          </el-form-item>
        </template>

        <el-button
          class="auth-card__submit"
          type="primary"
          size="large"
          :loading="loading"
          @click="onSubmit"
        >
          登 录
        </el-button>
      </el-form>

      <p class="auth-card__switch">
        还没有账号？
        <router-link :to="{ name: 'customer-register', query: route.query }">
          立即注册
        </router-link>
      </p>

      <p class="auth-card__guest">
        <router-link to="/">先随便逛逛 →</router-link>
      </p>

      <p class="auth-card__seller">
        卖家账号请走
        <router-link to="/seller/login">卖家后台登录 →</router-link>
      </p>
    </div>

    <SetPasswordDialog
      :model-value="showSetPassword"
      @update:model-value="onSetPasswordVisible"
      @done="onPasswordSet"
    />
  </div>
</template>

<style scoped>
.auth-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 60vh;
  padding: var(--sp-4) 0;
}

.auth-card {
  width: 100%;
  padding: var(--sp-6) var(--sp-5);
  background: var(--c-surface);
  border-radius: var(--r-card);
  box-shadow: var(--shadow-md);
}

.auth-card__head {
  margin-bottom: var(--sp-4);
  text-align: center;
}

.auth-card__title {
  margin: 0;
  font-size: var(--fs-xl);
  font-weight: 600;
}

.auth-card__subtitle {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
}

.auth-card__tabs {
  display: flex;
  gap: var(--sp-3);
  margin-bottom: var(--sp-4);
}

.auth-card__tabs button {
  padding: var(--sp-2) var(--sp-4);
  font-size: var(--fs-base);
  color: var(--c-text-sub);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: 999px;
  cursor: pointer;
}

.auth-card__tabs button:hover {
  color: var(--c-text);
  border-color: rgba(47, 93, 80, 0.35);
}

/* 选中态改用「浅墨绿底 + 深墨绿字」，避免深蓝实心色块压字、也减轻视觉重量 */
.auth-card__tabs button.is-active {
  color: var(--c-nav);
  background: var(--c-nav-soft);
  border-color: var(--c-nav);
  font-weight: 600;
}

.auth-card__code {
  display: flex;
  gap: var(--sp-2);
  width: 100%;
}

.auth-card__code .el-input {
  flex: 1;
}

.auth-card__submit {
  width: 100%;
  margin-top: var(--sp-2);
}

.auth-card__switch {
  margin: var(--sp-4) 0 0;
  font-size: var(--fs-sm);
  color: var(--c-text-sub);
  text-align: center;
}

.auth-card__guest {
  margin: var(--sp-2) 0 0;
  font-size: var(--fs-sm);
  text-align: center;
}

.auth-card__seller {
  margin: var(--sp-3) 0 0;
  padding-top: var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
  text-align: center;
  border-top: 1px dashed var(--c-border);
}
</style>