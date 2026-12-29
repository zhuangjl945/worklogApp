<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Tickets, Download, Printer, Finished } from '@element-plus/icons-vue'
import {
  inspectionRecordPage,
  inspectionRecordDetail,
  inspectionRecordExport,
  inspectionRecordReview,
  inspectionRecordDelete,
  inspectionItemToTicket
} from '../api/inspection'
import { can, currentProfile, ensurePermissions, ensureProfile } from '../utils/auth'
import { openInspectionPrint, resultText, ticketStatusText } from '../utils/inspectionPrint'
import { exportInspectionSummary, exportInspectionDetail } from '../utils/inspectionExcel'
import { parseFileUrlList } from '../utils/oss'
import { ensureSignedUrls, signedUrl, signedList } from '../utils/ossView'

const router = useRouter()
const loading = ref(false)
const exporting = ref(false)

const query = reactive({
  page: 1,
  size: 10,
  dateRange: null,
  status: null,
  abnormalOnly: false,
  mine: false
})

const pageData = reactive({ total: 0, records: [] })
const selection = ref([])

const canReview = computed(() => can('inspection.review', ['DEPT_ADMIN']))
// 本人档案：删除草稿按钮只对本人显示（服务端同样只放行本人）
const profile = ref(null)

const drawerVisible = ref(false)
const drawerLoading = ref(false)
const detail = ref(null)
// 正在转工单的巡检项 id
const ticketingId = ref(null)

// 详情（含复核/转单后的刷新）变化时预热附件签名地址，缩略图才显示得出来
watch(detail, (d) => {
  const keys = []
  for (const it of d?.items || []) keys.push(...parseFileUrlList(it.imageUrls))
  if (keys.length) ensureSignedUrls(keys)
})

const detailGroups = computed(() => {
  const out = []
  const map = new Map()
  for (const it of detail.value?.items || []) {
    const key = it.groupName || '其他'
    if (!map.has(key)) {
      map.set(key, [])
      out.push({ groupName: key, items: map.get(key) })
    }
    map.get(key).push(it)
  }
  return out
})

function filterParams() {
  const params = {}
  if (query.dateRange?.length === 2) {
    params.dateFrom = query.dateRange[0]
    params.dateTo = query.dateRange[1]
  }
  if (query.status !== null && query.status !== undefined && query.status !== '') params.status = query.status
  if (query.abnormalOnly) params.abnormalOnly = true
  if (query.mine) params.mine = true
  return params
}

async function fetchPage() {
  loading.value = true
  try {
    const resp = await inspectionRecordPage({ page: query.page, size: query.size, ...filterParams() })
    const data = resp.data
    pageData.total = data?.total || 0
    pageData.records = data?.records || []
  } catch (e) {
    ElMessage.error(e?.message || '加载巡检记录失败')
  } finally {
    loading.value = false
  }
}

function onSearch() {
  query.page = 1
  fetchPage()
}

function onReset() {
  query.page = 1
  query.size = 10
  query.dateRange = null
  query.status = null
  query.abnormalOnly = false
  query.mine = false
  fetchPage()
}

function onSelectionChange(rows) {
  selection.value = rows
}

async function openDetail(row) {
  drawerVisible.value = true
  drawerLoading.value = true
  detail.value = null
  try {
    const resp = await inspectionRecordDetail(row.id)
    detail.value = resp.data
  } catch (e) {
    ElMessage.error(e?.message || '加载巡检单失败')
    drawerVisible.value = false
  } finally {
    drawerLoading.value = false
  }
}

async function review(row) {
  try {
    await ElMessageBox.confirm(`确认复核 ${row.inspectDate} ${row.userName} 的巡检单？复核后系统留痕，纸质签字仍需在打印件上完成。`, '复核确认', {
      confirmButtonText: '确认复核', cancelButtonText: '取消', type: 'warning'
    })
  } catch {
    return
  }
  try {
    await inspectionRecordReview(row.id)
    ElMessage.success('复核完成')
    fetchPage()
    if (drawerVisible.value && detail.value?.record?.id === row.id) {
      const resp = await inspectionRecordDetail(row.id)
      detail.value = resp.data
    }
  } catch (e) {
    ElMessage.error(e?.message || '复核失败')
  }
}

async function removeDraft(row) {
  try {
    await ElMessageBox.confirm(`确认删除 ${row.inspectDate} 的草稿巡检单？`, '提示', {
      confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning'
    })
  } catch {
    return
  }
  try {
    await inspectionRecordDelete(row.id)
    ElMessage.success('删除成功')
    fetchPage()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}

async function fetchExportDetails(ids) {
  const params = ids ? { ids: ids.join(',') } : filterParams()
  const resp = await inspectionRecordExport(params)
  return resp.data || []
}

async function printRows(rows) {
  exporting.value = true
  try {
    const details = await fetchExportDetails(rows.map((r) => r.id))
    const r = openInspectionPrint(details)
    if (!r.ok) ElMessage.warning(r.message)
  } catch (e) {
    ElMessage.error(e?.message || '生成打印页失败')
  } finally {
    exporting.value = false
  }
}

function printOne(row) {
  printRows([row])
}

async function printSelected() {
  if (!selection.value.length) {
    ElMessage.warning('请先勾选要打印的巡检单')
    return
  }
  printRows(selection.value)
}

async function printDetail() {
  if (!detail.value) return
  const r = openInspectionPrint([detail.value])
  if (!r.ok) ElMessage.warning(r.message)
}

function exportSummary() {
  if (!pageData.records.length) {
    ElMessage.warning('当前列表没有可导出的记录')
    return
  }
  // 汇总导出用后端全量筛选结果（上限500单），不是只有当前页
  exporting.value = true
  fetchExportDetails(null)
    .then((details) => {
      if (!details.length) {
        ElMessage.warning('筛选条件下没有可导出的记录')
        return
      }
      exportInspectionSummary(details.map((d) => d.record))
    })
    .catch((e) => ElMessage.error(e?.message || '导出失败'))
    .finally(() => { exporting.value = false })
}

async function exportDetails(rows) {
  exporting.value = true
  try {
    const details = await fetchExportDetails(rows ? rows.map((r) => r.id) : null)
    if (!details.length) {
      ElMessage.warning('没有可导出的巡检明细')
      return
    }
    exportInspectionDetail(details)
  } catch (e) {
    ElMessage.error(e?.message || '导出失败')
  } finally {
    exporting.value = false
  }
}

function exportSelected() {
  if (!selection.value.length) {
    ElMessage.warning('请先勾选要导出的巡检单')
    return
  }
  exportDetails(selection.value)
}

function exportOne(row) {
  exportDetails([row])
}

function exportDetailDrawer() {
  if (!detail.value) return
  exportInspectionDetail([detail.value], `巡检单_${detail.value.record?.inspectDate || ''}`)
}

function fmtTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

function itemImages(row) {
  return parseFileUrlList(row?.imageUrls)
}

// 与工单受理台同一配色口径
function ticketTagType(code) {
  if (code === 0) return 'danger'
  if (code === 10 || code === 20) return 'warning'
  if (code === 30 || code === 40) return 'success'
  return 'info'
}

async function toTicket(item) {
  const rec = detail.value?.record
  if (!rec) return
  try {
    await ElMessageBox.confirm(
      `确认将异常项「${item.itemName}」转为问题受理工单？工单进入您所属科室的受理台，异常说明与附件一并带入，转单后不可撤销。`,
      '异常转工单',
      { confirmButtonText: '确认转单', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  ticketingId.value = item.id
  try {
    const resp = await inspectionItemToTicket(rec.id, item.id)
    ElMessage.success(`已生成工单 ${resp.data?.ticketNo || ''}，可在问题受理台跟进`)
    const d = await inspectionRecordDetail(rec.id)
    detail.value = d.data
  } catch (e) {
    ElMessage.error(e?.message || '转工单失败')
  } finally { ticketingId.value = null }
}

onMounted(async () => {
  // 与看板/报表页同一套路：先预热档案与权限点，按钮显隐才与服务端口径一致
  await Promise.all([ensureProfile(), ensurePermissions()])
  profile.value = currentProfile()
  fetchPage()
})
</script>

<template>
  <div class="page">
    <div class="toolbar">
      <div class="titleWrap">
        <el-icon class="titleIcon"><Tickets /></el-icon>
        <div class="title">巡检记录</div>
      </div>
      <div class="actions">
        <el-button :icon="Finished" @click="router.push('/inspection/today')">今日巡检</el-button>
        <el-button :icon="Printer" :loading="exporting" @click="printSelected">批量打印</el-button>
        <el-dropdown trigger="click" style="margin-left: 12px">
          <el-button :icon="Download" :loading="exporting">导出 Excel</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item @click="exportSummary">按筛选导出汇总</el-dropdown-item>
              <el-dropdown-item @click="exportDetails(null)">按筛选导出明细</el-dropdown-item>
              <el-dropdown-item divided @click="exportSelected">导出勾选明细</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <div class="content">
      <el-card shadow="never" class="card">
        <div class="filter-bar">
          <el-form :model="query" inline class="filter-form">
            <el-form-item label="巡检日期">
              <el-date-picker
                v-model="query.dateRange"
                type="daterange"
                value-format="YYYY-MM-DD"
                start-placeholder="开始日期"
                end-placeholder="结束日期"
                style="width: 260px"
              />
            </el-form-item>
            <el-form-item label="状态">
              <el-select v-model="query.status" clearable placeholder="全部" style="width: 120px">
                <el-option :value="1" label="草稿" />
                <el-option :value="2" label="已提交" />
              </el-select>
            </el-form-item>
            <el-form-item label="仅看异常">
              <el-switch v-model="query.abnormalOnly" />
            </el-form-item>
            <el-form-item label="只看本人">
              <el-switch v-model="query.mine" />
            </el-form-item>
            <el-form-item class="action-buttons">
              <el-button type="primary" @click="onSearch">查询</el-button>
              <el-button @click="onReset">重置</el-button>
            </el-form-item>
          </el-form>
        </div>

        <el-table
          :data="pageData.records"
          v-loading="loading"
          border
          size="default"
          @selection-change="onSelectionChange"
        >
          <el-table-column type="selection" width="46" />
          <el-table-column prop="inspectDate" label="巡检日期" width="110" align="center" />
          <el-table-column prop="userName" label="巡检人" width="100" />
          <el-table-column label="状态" width="90" align="center">
            <template #default="{ row }">
              <el-tag :type="row.status === 2 ? 'success' : 'warning'" size="small">
                {{ row.status === 2 ? '已提交' : '草稿' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="异常项" width="90" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.abnormalCount > 0" type="danger" size="small">{{ row.abnormalCount }} 项</el-tag>
              <span v-else>0</span>
            </template>
          </el-table-column>
          <el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip />
          <el-table-column label="复核" width="150">
            <template #default="{ row }">
              <span v-if="row.reviewerName">{{ row.reviewerName }}<br /><span class="subTime">{{ fmtTime(row.reviewTime) }}</span></span>
              <el-tag v-else-if="row.status === 2" type="info" size="small">未复核</el-tag>
              <span v-else>-</span>
            </template>
          </el-table-column>
          <el-table-column label="提交时间" width="150">
            <template #default="{ row }">{{ fmtTime(row.updateTime) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="240" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openDetail(row)">详情</el-button>
              <el-button link type="primary" size="small" @click="printOne(row)">打印</el-button>
              <el-button link type="primary" size="small" @click="exportOne(row)">导出</el-button>
              <el-button
                v-if="canReview && row.status === 2 && !row.reviewerName"
                link type="success" size="small" @click="review(row)"
              >复核</el-button>
              <el-button
                v-if="row.status === 1 && row.userId === profile?.id"
                link type="danger" size="small" @click="removeDraft(row)"
              >删除</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="pagination">
          <el-pagination
            v-model:current-page="query.page"
            v-model:page-size="query.size"
            :total="pageData.total"
            :page-sizes="[10, 20, 50, 100]"
            layout="total, sizes, prev, pager, next, jumper"
            @size-change="onSearch"
            @current-change="fetchPage"
          />
        </div>
      </el-card>
    </div>

    <el-drawer v-model="drawerVisible" title="巡检单详情" size="62%">
      <div v-loading="drawerLoading">
        <template v-if="detail">
          <div class="detailMeta">
            <el-descriptions :column="3" border size="small">
              <el-descriptions-item label="巡检日期">{{ detail.record.inspectDate }}</el-descriptions-item>
              <el-descriptions-item label="巡检人">{{ detail.record.userName }}</el-descriptions-item>
              <el-descriptions-item label="状态">{{ detail.record.status === 2 ? '已提交' : '草稿' }}</el-descriptions-item>
              <el-descriptions-item label="异常项">{{ detail.record.abnormalCount ?? 0 }} 项</el-descriptions-item>
              <el-descriptions-item label="复核人">{{ detail.record.reviewerName || '未复核' }}</el-descriptions-item>
              <el-descriptions-item label="复核时间">{{ fmtTime(detail.record.reviewTime) || '-' }}</el-descriptions-item>
              <el-descriptions-item v-if="detail.record.remark" label="备注" :span="3">{{ detail.record.remark }}</el-descriptions-item>
            </el-descriptions>
            <div class="detailActions">
              <el-button size="small" :icon="Printer" @click="printDetail">打印</el-button>
              <el-button size="small" :icon="Download" @click="exportDetailDrawer">导出 Excel</el-button>
              <el-button
                v-if="canReview && detail.record.status === 2 && !detail.record.reviewerName"
                size="small" type="success" @click="review(detail.record)"
              >复核确认</el-button>
            </div>
          </div>
          <el-card v-for="g in detailGroups" :key="g.groupName" shadow="never" class="card">
            <template #header><b>{{ g.groupName }}</b></template>
            <el-table :data="g.items" size="small" border>
              <el-table-column prop="itemName" label="巡检项" min-width="150" />
              <el-table-column prop="checkPoints" label="巡检要点" min-width="220" show-overflow-tooltip />
              <el-table-column label="结果" width="90" align="center">
                <template #default="{ row }">
                  <el-tag v-if="row.result === 2" type="danger" size="small">异常</el-tag>
                  <el-tag v-else-if="row.result === 3" type="info" size="small">不适用</el-tag>
                  <el-tag v-else-if="row.result === 1" type="success" size="small">正常</el-tag>
                  <span v-else class="subTime">{{ resultText(row.result) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="实测值" width="110" align="center">
                <template #default="{ row }">
                  {{ row.valueText ? row.valueText + (row.valueUnit ? ' ' + row.valueUnit : '') : '' }}
                </template>
              </el-table-column>
              <el-table-column prop="abnormalDesc" label="异常说明" min-width="160" show-overflow-tooltip />
              <el-table-column label="附件" width="120" align="center">
                <template #default="{ row }">
                  <div v-if="itemImages(row).length" class="attach-thumbs">
                    <el-image
                      v-for="(u, i) in itemImages(row)" :key="u"
                      :src="signedUrl(u)"
                      :preview-src-list="signedList(itemImages(row))"
                      :initial-index="i"
                      preview-teleported fit="cover" class="thumb-img"
                    />
                  </div>
                  <span v-else>—</span>
                </template>
              </el-table-column>
              <el-table-column label="关联工单" width="150" align="center">
                <template #default="{ row }">
                  <template v-if="row.ticketNo">
                    <div class="ticketNo">{{ row.ticketNo }}</div>
                    <el-tag size="small" :type="ticketTagType(row.ticketStatus)" disable-transitions>
                      {{ ticketStatusText(row.ticketStatus) || '未知状态' }}
                    </el-tag>
                  </template>
                  <el-button
                    v-else-if="detail.record.status === 2 && row.result === 2"
                    link type="warning" size="small"
                    :loading="ticketingId === row.id"
                    @click="toTicket(row)"
                  >转工单</el-button>
                  <span v-else>—</span>
                </template>
              </el-table-column>
            </el-table>
          </el-card>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.toolbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.titleWrap { display: flex; align-items: center; }
.titleIcon { font-size: 20px; margin-right: 8px; color: var(--el-color-primary); }
.title { font-size: 18px; font-weight: 600; }
.card { margin-bottom: 12px; }
.filter-bar { margin-bottom: 8px; }
.pagination { margin-top: 12px; display: flex; justify-content: flex-end; }
.subTime { color: var(--el-text-color-secondary); font-size: 12px; }
.detailMeta { margin-bottom: 12px; }
.detailActions { margin-top: 10px; }
.attach-thumbs { display: flex; align-items: center; justify-content: center; gap: 4px; flex-wrap: wrap; }
.thumb-img { width: 36px; height: 36px; border-radius: 5px; border: 1px solid var(--el-border-color-lighter); display: block; }
.ticketNo { font-size: 12px; font-weight: 600; margin-bottom: 2px; }
</style>