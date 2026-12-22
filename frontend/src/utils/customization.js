/**
 * 定制商品标记（FR-036 / R-13）。
 *
 * ACP line_items 只支持 {id, quantity}，无法传递模板/图案/配色/文字等定制参数。
 * 约定在商品结构化属性里写入：
 *   定制商品 = true
 *   下单方式 = 需回 Web 端下单
 * feed 会原样输出 attributes，智能体据此引导顾客回 Web 端下单；
 * 商品详情接口同时返回 attributes 与 is_custom，详情页据此展示引导。
 * 判定口径与后端 ProductService.isCustomProduct 保持一致。
 */
export const CUSTOM_ATTR_KEY = '定制商品'
export const CUSTOM_CHANNEL_KEY = '下单方式'
export const CUSTOM_CHANNEL_VALUE = '需回 Web 端下单'
export const CUSTOM_MARKER_TEXT = '需回 Web 端下单'

export const CUSTOM_MARKER_ATTRS = Object.freeze({
  [CUSTOM_ATTR_KEY]: true,
  [CUSTOM_CHANNEL_KEY]: CUSTOM_CHANNEL_VALUE,
})

function isTruthy(value) {
  if (value === true) return true
  if (typeof value === 'number') return value !== 0
  if (typeof value === 'string') {
    const text = value.trim().toLowerCase()
    return text === 'true' || text === 'yes' || text === '1' || text === '是'
  }
  return false
}

/** 是否为定制商品：优先后端 is_custom，缺失时按属性 / 描述兜底判定 */
export function isCustomProduct(product) {
  if (!product) return false
  if (product.is_custom === true) return true

  const attributes = product.attributes || {}
  if (isTruthy(attributes[CUSTOM_ATTR_KEY]) || isTruthy(attributes.customizable)) {
    return true
  }
  const channel = attributes[CUSTOM_CHANNEL_KEY]
  if (typeof channel === 'string' && channel.toLowerCase().includes('web')) {
    return true
  }
  return String(product.description || '').includes(CUSTOM_MARKER_TEXT)
}

/** 合并定制标记属性；开启时覆盖卖家手填的同名属性，避免冲突 */
export function withCustomMarker(attributes, customizable) {
  const merged = { ...(attributes || {}) }
  if (!customizable) return merged
  delete merged[CUSTOM_ATTR_KEY]
  delete merged[CUSTOM_CHANNEL_KEY]
  return { ...merged, ...CUSTOM_MARKER_ATTRS }
}
