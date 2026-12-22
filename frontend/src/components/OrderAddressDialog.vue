<script setup>
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

import { createAddress, listAddresses, updateOrderAddress } from '@/api/customer'
import { normalizeAddress } from '@/utils/shop'

/**
 * 订单收货地址选择弹窗（FR-029 配套）。
 *
 * 智能体下单时可能未传 shipping_address：支付前在本弹窗从地址簿选择已有地址，
 * 或当场新增一条地址，选中后固化到订单快照（PATCH /customer/orders/{id}/address）。
 */
const props = defineProps({
  modelValue: { type: Boolean, default: false },
  order: { type: Object, default: null },
})
const emit = defineEmits(['update:modelValue', 'success'])

const loading = ref(false)
const submitting = ref(false)
const addresses = ref([])
const selectedId = ref('')

/* ---------------- 新增地址表单 ---------------- */

const showForm = ref(false)
const saving = ref(false)
const formRef = ref()
const form = reactive({
  receiver: '',
  phone: '',
  province: '',
  city: '',
  district: '',
  detail: '',
  postalCode: '',
  isDefault: false,
})

const rules = {
  receiver: [
    { required: true, message: '请填写收货人', trigger: 'blur' },
    { max: 64, message: '收货人最多 64 个字', trigger: 'blur' },
  ],
  phone: [
    { required: true, message: '请填写联系电话', trigger: 'blur' },
    { pattern: /^\d{6,20}$/, message: '电话应为 6–20 位数字', trigger: 'blur' },
  ],
  province: [
    { required: true, message: '请填写省份', trigger: 'blur' },
    { max: 32, message: '省份最多 32 个字', trigger: 'blur' },
  ],
  city: [
    { required: true, message: '请填写城市', trigger: 'blur' },
    { max: 32, message: '城市最多 32 个字', trigger: 'blur' },
  ],
  district: [
    { required: true, message: '请填写区县', trigger: 'blur' },
    { max: 32, message: '区县最多 32 个字', trigger: 'blur' },
  ],
  detail: [
    { required: true, message: '请填写详细地址', trigger: 'blur' },
    { max: 200, message: '详细地址最多 200 个字', trigger: 'blur' },
  ],
  postalCode: [
    {
      pattern: /^$|^\d{6}$/,
      message: '邮编应为 6 位数字',
      trigger: 'blur',
    },
  ],
}

function resetForm() {
  form.receiver = ''
  form.phone = ''
  form.province = ''
  form.city = ''
  form.district = ''
  form.detail = ''
  form.postalCode = ''
  form.isDefault = false
}

function openForm() {
  resetForm()
  showForm.value = true
  formRef.value?.clearValidate()
}

function closeForm() {
  showForm.value = false
}

async function loadAddresses() {
  loading.value = true
  try {
    const data = await listAddresses()
    addresses.value = (data.items || [])
      .map(normalizeAddress)
      .filter(Boolean)
    const currentId = props.order?.address?.id
    const preferred =
      addresses.value.find((item) => item.id === currentId) ||
      addresses.value.find((item) => item.isDefault) ||
      addresses.value[0]
    selectedId.value = preferred?.id || ''
  } catch (error) {
    ElMessage.error(error.message)
    addresses.value = []
    selectedId.value = ''
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) return
    showForm.value = false
    resetForm()
    loadAddresses()
  },
)

async function onCreate() {
  if (saving.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  saving.value = true
  try {
    const data = await createAddress({
      receiver_name: form.receiver.trim(),
      receiver_phone: form.phone.trim(),
      province: form.province.trim(),
      city: form.city.trim(),
      district: form.district.trim(),
      detail: form.detail.trim(),
      postal_code: form.postalCode.trim(),
      is_default: form.isDefault,
    })
    const created = normalizeAddress(data?.address)
    if (created) {
      addresses.value.push(created)
      selectedId.value = created.id
    } else {
      await loadAddresses()
    }
    ElMessage.success(data?.message || '收货地址已保存')
    showForm.value = false
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    saving.value = false
  }
}

async function onConfirm() {
  if (submitting.value) return
  if (!selectedId.value) {
    ElMessage.warning('请先选择或新增一个收货地址')
    return
  }
  if (!props.order?.id) {
    ElMessage.error('订单信息缺失，请刷新后重试')
    return
  }

  submitting.value = true
  try {
    const data = await updateOrderAddress(props.order.id, selectedId.value)
    ElMessage.success(data?.message || '收货地址已更新')
    emit('success', data?.order || null)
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
    title="选择收货地址"
    width="580px"
    append-to-body
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-loading="loading" class="addr-picker">
      <p class="addr-picker__tip">
        该订单尚未关联收货地址，请从地址簿选择一条，或新增地址后继续支付。
      </p>

      <el-radio-group
        v-if="addresses.length"
        v-model="selectedId"
        class="addr-picker__list"
      >
        <el-radio
          v-for="address in addresses"
          :key="address.id"
          :value="address.id"
          border
          class="addr-picker__item"
        >
          <span class="addr-picker__head">
            {{ address.receiver }} {{ address.phone }}
            <el-tag v-if="address.isDefault" size="small" type="primary">默认</el-tag>
          </span>
          <span class="addr-picker__text">{{ address.fullAddress || '—' }}</span>
        </el-radio>
      </el-radio-group>

      <p v-else-if="!loading && !showForm" class="addr-picker__empty">
        还没有收货地址，请先新增一条。
      </p>

      <el-button
        v-if="!showForm"
        class="addr-picker__add"
        link
        type="primary"
        @click="openForm"
      >
        ＋ 新增收货地址
      </el-button>

      <div v-if="showForm" class="addr-form">
        <div class="addr-form__head">
          <h3 class="addr-form__title">新增收货地址</h3>
          <el-button link @click="closeForm">收起</el-button>
        </div>
        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          size="default"
          @submit.prevent="onCreate"
        >
          <div class="addr-form__grid">
            <el-form-item label="收货人" prop="receiver">
              <el-input v-model="form.receiver" maxlength="64" placeholder="收货人姓名" />
            </el-form-item>
            <el-form-item label="联系电话" prop="phone">
              <el-input
                v-model="form.phone"
                maxlength="20"
                inputmode="numeric"
                placeholder="11 位手机号"
              />
            </el-form-item>
          </div>
          <div class="addr-form__grid addr-form__grid--three">
            <el-form-item label="省份" prop="province">
              <el-input v-model="form.province" maxlength="32" placeholder="省 / 自治区" />
            </el-form-item>
            <el-form-item label="城市" prop="city">
              <el-input v-model="form.city" maxlength="32" placeholder="市" />
            </el-form-item>
            <el-form-item label="区县" prop="district">
              <el-input v-model="form.district" maxlength="32" placeholder="区 / 县" />
            </el-form-item>
          </div>
          <el-form-item label="详细地址" prop="detail">
            <el-input
              v-model="form.detail"
              type="textarea"
              :rows="2"
              maxlength="200"
              placeholder="街道、门牌号、楼层房间号等"
            />
          </el-form-item>
          <div class="addr-form__grid">
            <el-form-item label="邮政编码（选填）" prop="postalCode">
              <el-input v-model="form.postalCode" maxlength="6" inputmode="numeric" placeholder="6 位数字" />
            </el-form-item>
            <el-form-item label=" " class="addr-form__default">
              <el-checkbox v-model="form.isDefault">设为默认地址</el-checkbox>
            </el-form-item>
          </div>

          <div class="addr-form__actions">
            <el-button :disabled="saving" @click="closeForm">取消</el-button>
            <el-button type="primary" :loading="saving" @click="onCreate">
              保存地址
            </el-button>
          </div>
        </el-form>
      </div>
    </div>

    <template #footer>
      <el-button :disabled="submitting" @click="emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :disabled="!selectedId || showForm"
        :loading="submitting"
        @click="onConfirm"
      >
        确认使用该地址
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.addr-picker__tip {
  margin: 0 0 var(--sp-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
  color: var(--c-text-sub);
}

.addr-picker__list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  width: 100%;
  max-height: 280px;
  overflow-y: auto;
}

.addr-picker__item {
  width: 100%;
  height: auto;
  margin: 0;
  padding: var(--sp-3);
  align-items: flex-start;
  border-radius: var(--r-card);
}

.addr-picker__item :deep(.el-radio__label) {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  white-space: normal;
  color: var(--c-text);
}

.addr-picker__head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  font-weight: 600;
}

.addr-picker__text {
  font-size: var(--fs-sm);
  line-height: 1.5;
  color: var(--c-text-sub);
  word-break: break-all;
}

.addr-picker__empty {
  margin: 0 0 var(--sp-2);
  padding: var(--sp-4);
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
  text-align: center;
  background: var(--c-bg);
  border: 1px dashed var(--c-border);
  border-radius: var(--r-card);
}

.addr-picker__add {
  margin-top: var(--sp-2);
}

.addr-form {
  margin-top: var(--sp-3);
  padding: var(--sp-3);
  background: var(--c-bg);
  border: 1px solid var(--c-border);
  border-radius: var(--r-card);
}

.addr-form__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--sp-2);
}

.addr-form__title {
  margin: 0;
  font-size: var(--fs-base);
  font-weight: 600;
}

.addr-form__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 var(--sp-3);
}

.addr-form__grid--three {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.addr-form__default :deep(.el-form-item__label) {
  visibility: hidden;
}

.addr-form__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--sp-2);
}
</style>
