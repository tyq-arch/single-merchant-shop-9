<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

import { listOrders } from '@/api/customer'
import EmptyState from '@/components/EmptyState.vue'
import StatusTag from '@/components/StatusTag.vue'
import { formatPrice } from '@/utils/format'
import {
  ORDER_STATUS_OPTIONS,
  cancelReasonText,
  formatCountdown,
  normalizeOrder,
  orderItemCount,
  orderItemsSummary,
  paymentDeadline,
} from '@/utils/shop'

/**
 * C 我的订单 —— 挑战 C。
 *
 * 订单 7 态 + 已取消；记录含订单号、商品清单、总金额、支付状态、
 * 物流状态、下单时间、订单状态（FR-030）。
 * 智能体订单同样落在本列表：初始为「待支付」，24 小时未支付由系统自动取消；
 * 交易完成后可就订单内商品申请售后，复用既有售后服务页（FR-037）。
 */
const loading = ref(true)
const items = ref([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const status = ref('')

/** 每秒刷新待支付倒计时（口径与订单详情一致：下单时间 + 24h） */
const now = ref(Date.now())
let timer = null
let expireReloaded = false

function payExpired(order) {
  const deadline = paymentDeadline(order)
  return Boolean(deadline) && deadline.getTime() - now.value <= 0
}

function payTip(order) {
  const deadline = paymentDeadline(order)
  if (!deadline) return '待支付：请在 24 小时内完成支付，超时订单将自动取消'
  const remaining = deadline.getTime() - now.value
  if (remaining <= 0) return '待支付已超过 24 小时，系统将自动取消订单并回补库存'
  return `待支付：剩余 ${formatCountdown(remaining)}，超时订单将自动取消`
}

const hasExpiredPending = computed(() =>
  items.value.some((order) => order.status === 'PENDING_PAYMENT' && payExpired(order)),
)

// 倒计时归零后主动刷新一次，等后端定时任务把订单置为已取消
watch(hasExpiredPending, (expired) => {
  if (!expired || expireReloaded) return
  expireReloaded = true
  load()
})

function afterSalesOf(order) {
  return Array.isArray(order?.aftersales) ? order.aftersales : []
}

function latestAfterSale(order) {
  return afterSalesOf(order)[0] || null
}

function cancelTip(order) {
  const reason = cancelReasonText(order)
  const at = order?.cancelled_at || order?.cancelledAt || ''
  return at ? `${reason} · ${at}` : reason
}

function showActions(order) {
  return order.status === 'COMPLETED' || afterSalesOf(order).length > 0
}

async function load() {
  loading.value = true
  try {
    const result = await listOrders({
      page: page.value,
      page_size: pageSize.value,
      status: status.value || undefined,
    })
    items.value = (result.items || []).map(normalizeOrder)
    total.value = result.total || 0
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    loading.value = false
  }
}

function onFilterChange() {
  page.value = 1
  expireReloaded = false
  load()
}

function onPageChange(nextPage) {
  page.value = nextPage
  expireReloaded = false
  load()
}

onMounted(() => {
  load()
  timer = setInterval(() => {
    now.value = Date.now()
  }, 1000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<template>
  <div class="orders">
    <div class="orders__bar">
      <el-select
        v-model="status"
        class="orders__filter"
        placeholder="全部状态"
        @change="onFilterChange"
      >
        <el-option
          v-for="option in ORDER_STATUS_OPTIONS"
          :key="option.value"
          :label="option.label"
          :value="option.value"
        />
      </el-select>
      <span class="orders__hint">共 {{ total }} 笔订单</span>
    </div>

    <div v-loading="loading" class="orders__body">
      <template v-if="items.length">
        <article v-for="order in items" :key="order.id" class="order-card">
          <router-link
            :to="{ name: 'customer-order-detail', params: { id: order.id } }"
            class="order-card__main"
          >
            <div class="order-card__head">
              <span class="order-card__no">
                订单号：{{ order.order_no || order.id }}
              </span>
              <StatusTag :status="order.status" :label="order.statusLabel" />
            </div>

            <p class="order-card__items">{{ orderItemsSummary(order) }}</p>

            <p v-if="order.address" class="order-card__address">
              📍 {{ order.address.receiver }} {{ order.address.phone }}
              {{ order.address.fullAddress }}
            </p>

            <p
              v-if="order.status === 'PENDING_PAYMENT'"
              class="order-card__tip"
              :class="{ 'order-card__tip--expired': payExpired(order) }"
            >
              {{ payTip(order) }}
            </p>
            <p
              v-else-if="order.status === 'CANCELLED'"
              class="order-card__tip order-card__tip--muted"
            >
              取消：{{ cancelTip(order) }}
            </p>
            <p
              v-else-if="order.payment && order.payment.statusLabel !== '未支付'"
              class="order-card__tip order-card__tip--muted"
            >
              支付：{{ order.payment.methodLabel }} · {{ order.payment.statusLabel }}
            </p>
            <p v-if="order.shipment" class="order-card__tip order-card__tip--muted">
              物流：{{ order.shipment.carrierName }}
              {{ order.shipment.trackingNo }} · {{ order.shipment.statusLabel }}
            </p>
            <p v-if="latestAfterSale(order)" class="order-card__tip order-card__tip--muted">
              售后：{{ latestAfterSale(order).statusLabel || '已申请' }}
              <template v-if="afterSalesOf(order).length > 1">
                （共 {{ afterSalesOf(order).length }} 笔）
              </template>
            </p>

            <div class="order-card__foot">
              <span class="order-card__time">{{ order.created_at || '—' }}</span>
              <span class="order-card__amount">
                共 {{ orderItemCount(order) }} 件 ·
                <span class="price">{{ formatPrice(order.total_amount) }}</span>
              </span>
            </div>
          </router-link>

          <div v-if="showActions(order)" class="order-card__actions">
            <router-link
              v-if="order.status === 'COMPLETED'"
              class="order-card__action"
              :to="{
                name: 'customer-order-detail',
                params: { id: order.id },
                query: { aftersale: '1' },
              }"
            >
              申请售后
            </router-link>
            <router-link
              v-if="latestAfterSale(order)"
              class="order-card__action"
              :to="{
                name: 'customer-aftersale-detail',
                params: { id: latestAfterSale(order).id },
              }"
            >
              查看售后
            </router-link>
            <router-link class="order-card__action" :to="{ name: 'customer-aftersales' }">
              售后服务
            </router-link>
          </div>
        </article>
      </template>

      <EmptyState
        v-else-if="!loading"
        icon="🧾"
        text="还没有订单"
        hint="从购物车选件下单后，订单会出现在这里"
      >
        <router-link class="orders__link" to="/">去逛逛</router-link>
      </EmptyState>
    </div>

    <div v-if="total > pageSize" class="orders__pager">
      <el-pagination
        v-model:current-page="page"
        :page-size="pageSize"
        :total="total"
        layout="prev, pager, next"
        small
        background
        @current-change="onPageChange"
      />
    </div>
  </div>
</template>

<style scoped>
.orders__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-3);
}

.orders__filter {
  width: 150px;
}

.orders__hint {
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
}

.orders__body {
  min-height: 200px;
}

.order-card {
  display: block;
  color: inherit;
  background: var(--c-surface);
  border-radius: var(--r-card);
  box-shadow: var(--shadow-sm);
}

.order-card__main {
  display: block;
  padding: var(--sp-3);
  color: inherit;
}

.order-card + .order-card {
  margin-top: var(--sp-3);
}

.order-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
}

.order-card__no {
  min-width: 0;
  font-size: var(--fs-sm);
  color: var(--c-text-sub);
  word-break: break-all;
}

.order-card__items {
  margin: var(--sp-2) 0;
  font-size: var(--fs-base);
  font-weight: 600;
  word-break: break-all;
}

.order-card__address {
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--c-text-sub);
  word-break: break-all;
}

.order-card__tip {
  margin: 0 0 var(--sp-1);
  font-size: 12px;
  color: var(--c-warning);
  word-break: break-all;
}

.order-card__tip--muted {
  color: var(--c-text-sub);
}

.order-card__tip--expired {
  color: var(--c-danger);
}

.order-card__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  border-top: 1px solid var(--c-border);
}

.order-card__action {
  color: var(--c-primary);
}

.order-card__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
}

.order-card__time {
  color: var(--c-text-weak);
}

.order-card__amount {
  color: var(--c-text-sub);
}

.orders__pager {
  display: flex;
  justify-content: center;
  margin-top: var(--sp-4);
}

.orders__link {
  color: var(--c-primary);
}
</style>
