<script setup>
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

import { setPassword } from '@/api/customer'
import { PASSWORD_MAX, PASSWORD_RULE_TEXT, validateCustomerPassword } from '@/utils/validate'

/**
 * 设置登录密码弹窗 —— 手机号验证码自动建号的账号没有可用密码，登录后引导补设。
 * 可跳过，之后在个人中心仍可设置。
 */
const props = defineProps({
  modelValue: { type: Boolean, default: false },
})
const emit = defineEmits(['update:modelValue', 'done'])

const formRef = ref()
const submitting = ref(false)
const form = reactive({
  newPassword: '',
  confirmPassword: '',
})

function passwordValidator(_rule, value, callback) {
  const message = validateCustomerPassword(value)
  message ? callback(new Error(message)) : callback()
}

const rules = {
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { validator: passwordValidator, trigger: 'blur' },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value !== form.newPassword) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur',
    },
  ],
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      form.newPassword = ''
      form.confirmPassword = ''
      formRef.value?.clearValidate()
    }
  },
)

function onSkip() {
  emit('update:modelValue', false)
}

async function onSubmit() {
  if (submitting.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  submitting.value = true
  try {
    const data = await setPassword({ new_password: form.newPassword })
    emit('done', data?.customer || null)
    emit('update:modelValue', false)
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="设置登录密码"
    width="460px"
    :close-on-click-modal="false"
    append-to-body
    @update:model-value="emit('update:modelValue', $event)"
  >
    <p class="set-password__tip">
      当前账号由手机号验证码自动创建，尚未设置登录密码。设置后也可使用「用户名 + 密码」登录。
    </p>

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-position="top"
      @submit.prevent="onSubmit"
    >
      <el-form-item label="新密码" prop="newPassword">
        <el-input
          v-model="form.newPassword"
          type="password"
          show-password
          :placeholder="PASSWORD_RULE_TEXT"
          :maxlength="PASSWORD_MAX"
          autocomplete="new-password"
        />
        <p class="set-password__hint">{{ PASSWORD_RULE_TEXT }}</p>
      </el-form-item>
      <el-form-item label="确认新密码" prop="confirmPassword">
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
          placeholder="请再次输入新密码"
          :maxlength="PASSWORD_MAX"
          autocomplete="new-password"
          @keyup.enter="onSubmit"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button :disabled="submitting" @click="onSkip">暂不设置</el-button>
      <el-button type="primary" :loading="submitting" @click="onSubmit">保存密码</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.set-password__tip {
  margin: 0 0 var(--sp-4);
  font-size: var(--fs-sm);
  line-height: 1.6;
  color: var(--c-text-sub);
}

.set-password__hint {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-sm);
  line-height: 1.4;
  color: var(--c-text-weak);
}
</style>
