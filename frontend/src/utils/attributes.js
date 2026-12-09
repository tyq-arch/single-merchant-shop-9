/**
 * 商品结构化属性（需求 FR-012 / R-03）。
 *
 * 智能体 feed 的 `attributes` 字段直接取自卖家在发布商品时填写的键值对，
 * 因此这里的校验口径必须与后端 `SellerController.normalizeAttributes` 对齐：
 *   - 最多 20 项；属性名去空白后非空、≤64 个字符、不可重复；
 *   - 取值支持文本 / 数字 / 是-否 / 多值文本（1~20 个），单个文本 ≤200 个字符。
 *
 * 前端先校验一遍只是为了少跑一次 400 请求，最终以后端为准。
 */
export const ATTRIBUTE_MAX_ITEMS = 20
export const ATTRIBUTE_KEY_MAX = 64
export const ATTRIBUTE_VALUE_MAX = 200
export const ATTRIBUTE_VALUE_MAX_ITEMS = 20

/** 取值类型：文本 / 数字 / 是-否 / 多值文本 */
export const ATTRIBUTE_TYPES = [
  { value: 'text', label: '文本' },
  { value: 'number', label: '数字' },
  { value: 'boolean', label: '是/否' },
  { value: 'list', label: '多值文本' },
]

/** 空行 —— 与 AttributeEditor 的行结构保持一致 */
export function emptyAttributeRow() {
  return { key: '', type: 'text', value: '', values: [] }
}

function asText(value) {
  return String(value ?? '').trim()
}

/** 整行都没填（无属性名、无取值）时忽略，避免尾部空行卡住发布 */
function isBlankRow(row) {
  if (asText(row?.key)) return false
  const values = Array.isArray(row?.values) ? row.values : []
  const value = row?.value
  return (value === '' || value === null || value === undefined) && !values.length
}

/**
 * 把编辑器行数据转成后端需要的 `attributes` 对象。
 *
 * @param {Array} rows AttributeEditor 的 v-model
 * @returns {{ attributes: Object, error: string }} error 非空时 attributes 为空对象
 */
export function buildAttributes(rows) {
  const fail = (error) => ({ attributes: {}, error })
  const list = (Array.isArray(rows) ? rows : []).filter((row) => !isBlankRow(row))

  if (!list.length) return { attributes: {}, error: '' }
  if (list.length > ATTRIBUTE_MAX_ITEMS) {
    return fail(`商品属性最多 ${ATTRIBUTE_MAX_ITEMS} 项`)
  }

  const attributes = {}
  for (const row of list) {
    const key = asText(row.key)
    if (!key) return fail('属性名不能为空')
    if (key.length > ATTRIBUTE_KEY_MAX) {
      return fail(`属性名「${key}」不能超过 ${ATTRIBUTE_KEY_MAX} 个字符`)
    }
    if (Object.prototype.hasOwnProperty.call(attributes, key)) {
      return fail(`属性名重复：${key}`)
    }

    const type = row.type || 'text'

    if (type === 'number') {
      const raw = asText(row.value)
      if (!raw) return fail(`属性「${key}」的取值不能为空`)
      const number = Number(raw)
      if (!Number.isFinite(number)) return fail(`属性「${key}」的取值必须是数字`)
      attributes[key] = number
      continue
    }

    if (type === 'boolean') {
      attributes[key] = row.value === true || row.value === 'true'
      continue
    }

    if (type === 'list') {
      const values = (Array.isArray(row.values) ? row.values : [])
        .map(asText)
        .filter(Boolean)
      if (!values.length) return fail(`属性「${key}」至少需要 1 个取值`)
      if (values.length > ATTRIBUTE_VALUE_MAX_ITEMS) {
        return fail(`属性「${key}」的取值数量应为 1~${ATTRIBUTE_VALUE_MAX_ITEMS} 个`)
      }
      if (values.some((value) => value.length > ATTRIBUTE_VALUE_MAX)) {
        return fail(`属性「${key}」的单个取值不能超过 ${ATTRIBUTE_VALUE_MAX} 个字符`)
      }
      attributes[key] = values
      continue
    }

    const value = asText(row.value)
    if (!value) return fail(`属性「${key}」的取值不能为空`)
    if (value.length > ATTRIBUTE_VALUE_MAX) {
      return fail(`属性「${key}」的单个取值不能超过 ${ATTRIBUTE_VALUE_MAX} 个字符`)
    }
    attributes[key] = value
  }

  return { attributes, error: '' }
}
