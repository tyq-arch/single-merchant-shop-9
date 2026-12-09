<script setup>
import { ElMessage } from 'element-plus'

import {
  ATTRIBUTE_KEY_MAX,
  ATTRIBUTE_MAX_ITEMS,
  ATTRIBUTE_TYPES,
  ATTRIBUTE_VALUE_MAX,
  ATTRIBUTE_VALUE_MAX_ITEMS,
  emptyAttributeRow,
} from '@/utils/attributes'

/**
 * 商品结构化属性编辑器（FR-012 / R-03）。
 *
 * 这些键值对会被 `/api/agent/feed` 原样输出给购物智能体（`attributes`），
 * 不填时 feed 返回 `{}`，智能体只能靠类别 + 描述兜底。
 *
 * 组件只维护行数据，落库前的校验与类型转换由 `buildAttributes` 负责。
 */
const props = defineProps({
  modelValue: { type: Array, default: () => [] },
  max: { type: Number, default: ATTRIBUTE_MAX_ITEMS },
})

const emit = defineEmits(['update:modelValue'])

function updateRow(index, patch) {
  emit(
    'update:modelValue',
    props.modelValue.map((row, i) => (i === index ? { ...row, ...patch } : row)),
  )
}

function addRow() {
  if (props.modelValue.length >= props.max) {
    ElMessage.warning(`商品属性最多 ${props.max} 项`)
    return
  }
  emit('update:modelValue', [...props.modelValue, emptyAttributeRow()])
}

function removeRow(index) {
  emit(
    'update:modelValue',
    props.modelValue.filter((_, i) => i !== index),
  )
}

/** 切换取值类型：尽量保留已输入的文本，避免切换类型把内容清空 */
function onTypeChange(index, row, type) {
  const textValue = String(row.value ?? '').trim()
  const values = Array.isArray(row.values) ? row.values : []

  if (type === 'boolean') {
    updateRow(index, { type, value: row.value === true, values: [] })
    return
  }
  if (type === 'list') {
    updateRow(index, { type, values: values.length ? values : textValue ? [textValue] : [] })
    return
  }
  updateRow(index, {
    type,
    value: type === 'number' ? '' : values.length ? values.join('、') : row.value,
    values: [],
  })
}
</script>

<template>
  <div class="attr-editor">
    <div v-if="modelValue.length" class="attr-editor__rows">
      <div
        v-for="(row, index) in modelValue"
        :key="index"
        class="attr-editor__row"
      >
        <el-input
          :model-value="row.key"
          :maxlength="ATTRIBUTE_KEY_MAX"
          placeholder="属性名，如 颜色"
          class="attr-editor__key"
          @update:model-value="(value) => updateRow(index, { key: value })"
        />

        <el-select
          :model-value="row.type"
          class="attr-editor__type"
          @update:model-value="(type) => onTypeChange(index, row, type)"
        >
          <el-option
            v-for="type in ATTRIBUTE_TYPES"
            :key="type.value"
            :label="type.label"
            :value="type.value"
          />
        </el-select>

        <el-select
          v-if="row.type === 'list'"
          :model-value="row.values"
          multiple
          filterable
          allow-create
          default-first-option
          :multiple-limit="ATTRIBUTE_VALUE_MAX_ITEMS"
          placeholder="输入取值后回车，可添加多个"
          class="attr-editor__value"
          @update:model-value="(values) => updateRow(index, { values })"
        />

        <el-switch
          v-else-if="row.type === 'boolean'"
          :model-value="row.value === true"
          active-text="是"
          inactive-text="否"
          class="attr-editor__switch"
          @update:model-value="(value) => updateRow(index, { value: value === true })"
        />

        <el-input
          v-else
          :model-value="row.value"
          :maxlength="ATTRIBUTE_VALUE_MAX"
          :inputmode="row.type === 'number' ? 'decimal' : 'text'"
          :placeholder="row.type === 'number' ? '数值，如 0.5' : '取值，如 黑色'"
          class="attr-editor__value"
          @update:model-value="(value) => updateRow(index, { value })"
        />

        <el-button link type="danger" @click="removeRow(index)">移除</el-button>
      </div>
    </div>

    <div class="attr-editor__actions">
      <el-button
        plain
        :disabled="modelValue.length >= max"
        @click="addRow"
      >
        ＋ 添加属性
      </el-button>
      <span class="attr-editor__count">{{ modelValue.length }}/{{ max }}</span>
    </div>

    <p class="attr-editor__hint">
      可选。填写后会写入购物智能体的商品 feed（`attributes` 字段），方便智能体按规格筛选；
      「多值文本」适合颜色、尺码这类可多选的属性，每个取值最多
      {{ ATTRIBUTE_VALUE_MAX }} 个字符。不填时智能体只能靠类别与描述兜底。
    </p>
  </div>
</template>

<style scoped>
.attr-editor {
  width: 100%;
  max-width: 640px;
}

.attr-editor__rows {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin-bottom: var(--sp-2);
}

.attr-editor__row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}

.attr-editor__key {
  width: 150px;
  flex: none;
}

.attr-editor__type {
  width: 104px;
  flex: none;
}

.attr-editor__value {
  flex: 1;
  min-width: 0;
}

.attr-editor__switch {
  flex: 1;
}

.attr-editor__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}

.attr-editor__count {
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
}

.attr-editor__hint {
  margin: var(--sp-2) 0 0;
  font-size: var(--fs-sm);
  line-height: 1.6;
  color: var(--c-text-weak);
}
</style>
