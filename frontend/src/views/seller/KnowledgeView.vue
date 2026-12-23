<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

import {
  createKnowledge,
  deleteKnowledge,
  listKnowledge,
  updateKnowledge,
} from '@/api/seller'

/**
 * 商家知识库管理（阶段 4 RAG）。
 *
 * 条目用于商家智能体答疑：检索按 TF-IDF 向量余弦 + 关键词命中排序，
 * 后台修改后下一次智能体提问立即生效，不需要重建索引。
 */
const CATEGORY_OPTIONS = [
  { value: 'shipping', label: '发货配送' },
  { value: 'returns', label: '退换货' },
  { value: 'warranty', label: '保修维修' },
  { value: 'custom', label: '定制服务' },
  { value: 'invoice', label: '发票' },
  { value: 'payment', label: '支付方式' },
  { value: 'stock', label: '库存补货' },
  { value: 'service', label: '其他服务' },
]

const loading = ref(true)
const items = ref([])
const total = ref(0)
const query = reactive({
  keyword: '',
  page: 1,
  page_size: 20,
})

const dialogVisible = ref(false)
const saving = ref(false)
const editingId = ref('')
const form = reactive({
  category: 'service',
  title: '',
  content: '',
  keywords: '',
  sort_order: 0,
})

function resetForm() {
  form.category = 'service'
  form.title = ''
  form.content = ''
  form.keywords = ''
  form.sort_order = 0
}

async function load() {
  loading.value = true
  try {
    const data = await listKnowledge({
      keyword: query.keyword.trim() || undefined,
      page: query.page,
      page_size: query.page_size,
    })
    items.value = data.items || []
    total.value = data.total || 0
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    loading.value = false
  }
}

function onSearch() {
  query.page = 1
  load()
}

function onReset() {
  query.keyword = ''
  query.page = 1
  load()
}

function onPageChange(page) {
  query.page = page
  load()
}

function openCreate() {
  editingId.value = ''
  resetForm()
  dialogVisible.value = true
}

function openEdit(item) {
  editingId.value = item.id
  form.category = item.category || 'service'
  form.title = item.title || ''
  form.content = item.content || ''
  form.keywords = item.keywords || ''
  form.sort_order = item.sort_order ?? 0
  dialogVisible.value = true
}

async function save() {
  const category = form.category.trim()
  const title = form.title.trim()
  const content = form.content.trim()
  if (!category) {
    ElMessage.warning('请填写分类')
    return
  }
  if (!title) {
    ElMessage.warning('请填写标题')
    return
  }
  if (!content) {
    ElMessage.warning('请填写正文内容')
    return
  }
  const sortOrder = Number(form.sort_order)
  if (!Number.isInteger(sortOrder) || sortOrder < 0) {
    ElMessage.warning('排序号必须是非负整数')
    return
  }

  saving.value = true
  try {
    const payload = {
      category,
      title,
      content,
      keywords: form.keywords.trim(),
      sort_order: sortOrder,
    }
    const data = editingId.value
      ? await updateKnowledge(editingId.value, payload)
      : await createKnowledge(payload)
    ElMessage.success(data?.message || '保存成功')
    dialogVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    saving.value = false
  }
}

async function onDelete(item) {
  try {
    await ElMessageBox.confirm(
      `删除知识条目「${item.title}」后，商家智能体将不再检索到这条政策。确认删除？`,
      '删除知识条目',
      {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning',
      },
    )
  } catch {
    return
  }

  try {
    const data = await deleteKnowledge(item.id)
    ElMessage.success(data?.message || '已删除')
    if (items.value.length === 1 && query.page > 1) {
      query.page -= 1
    }
    await load()
  } catch (error) {
    ElMessage.error(error.message)
  }
}

onMounted(load)
</script>

<template>
  <div class="knowledge-page">
    <div class="knowledge-toolbar">
      <div class="knowledge-toolbar__left">
        <el-input
          v-model="query.keyword"
          clearable
          placeholder="搜索标题 / 正文 / 关键词 / 分类"
          class="knowledge-search"
          @keyup.enter="onSearch"
          @clear="onSearch"
        />
        <el-button type="primary" @click="onSearch">搜索</el-button>
        <el-button @click="onReset">重置</el-button>
      </div>
      <el-button type="success" @click="openCreate">新增知识条目</el-button>
    </div>

    <div class="knowledge-hint">
      知识库用于商家智能体答疑：系统会按问题相关度检索条目并注入回答。关键词用逗号分隔，
      例如「定制,刻字,周期」；标题、正文和关键词越准确，检索越容易命中。
    </div>

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <el-table-column prop="title" label="标题" min-width="140" show-overflow-tooltip />
        <el-table-column label="分类" width="110">
          <template #default="{ row }">
            <el-tag size="small">{{ row.category }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="content" label="正文" min-width="260" show-overflow-tooltip />
        <el-table-column prop="keywords" label="关键词" min-width="160" show-overflow-tooltip />
        <el-table-column prop="sort_order" label="排序" width="70" align="center" />
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" @click="onDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="暂无知识条目" />
        </template>
      </el-table>

      <div class="knowledge-pagination">
        <el-pagination
          v-if="total > query.page_size"
          background
          layout="total, prev, pager, next"
          :current-page="query.page"
          :page-size="query.page_size"
          :total="total"
          @current-change="onPageChange"
        />
        <span v-else class="knowledge-total">共 {{ total }} 条</span>
      </div>
    </el-card>

    <el-dialog
      v-model="dialogVisible"
      :title="editingId ? '编辑知识条目' : '新增知识条目'"
      width="640px"
      destroy-on-close
    >
      <el-form label-width="90px">
        <el-form-item label="分类" required>
          <el-select
            v-model="form.category"
            filterable
            allow-create
            default-first-option
            placeholder="选择或输入分类"
            style="width: 100%"
          >
            <el-option
              v-for="item in CATEGORY_OPTIONS"
              :key="item.value"
              :label="`${item.label}（${item.value}）`"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="100" show-word-limit placeholder="如：定制服务" />
        </el-form-item>
        <el-form-item label="关键词">
          <el-input
            v-model="form.keywords"
            maxlength="500"
            placeholder="逗号分隔，如：定制,刻字,刻名,周期,批量"
          />
        </el-form-item>
        <el-form-item label="排序号">
          <el-input-number v-model="form.sort_order" :min="0" :max="9999" :step="1" />
          <span class="form-hint">数字越小越靠前</span>
        </el-form-item>
        <el-form-item label="正文" required>
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="8"
            maxlength="5000"
            show-word-limit
            placeholder="填写政策或商品说明正文；没有的能力请明确写不支持，不要编造。"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.knowledge-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-3);
  flex-wrap: wrap;
}

.knowledge-toolbar__left {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}

.knowledge-search {
  width: 280px;
}

.knowledge-hint {
  margin-bottom: var(--sp-3);
  padding: 10px 12px;
  font-size: var(--fs-sm);
  color: var(--c-text-sub);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: 8px;
  line-height: 1.7;
}

.knowledge-pagination {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  margin-top: var(--sp-3);
}

.knowledge-total {
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
}

.form-hint {
  margin-left: 12px;
  font-size: var(--fs-sm);
  color: var(--c-text-weak);
}
</style>
