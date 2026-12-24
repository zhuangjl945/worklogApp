<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Document, RefreshRight } from '@element-plus/icons-vue'
import { auditModules, loginLogPage, opLogPage } from '../api/audit'

/* ============================================================
   操作日志（含登录日志）
   ------------------------------------------------------------
   只读页面：谁在什么时候对哪个对象做了什么、登录成功还是失败。
   记录由后端 OpLogFilter / AuthController 自动落库，这里不提供删改；
   过期清理由后端按保留期（默认 180 天）统一做。
   ============================================================ */

const activeTab = ref('op')
const moduleOptions = ref([])

const op = reactive({
  loading: false,
  rows: [],
  total: 0,
  page: 1,
  size: 20,
  keyword: '',
  module: null,
  success: null,
  range: []
})

const login = reactive({
  loading: false,
  loaded: false,
  rows: [],
  total: 0,
  page: 1,
  size: 20,
  keyword: '',
  success: null,
  range: []
})

/** 时间范围选择日的边界：开始 00:00:00，结束 23:59:59 */
const defaultTime = [new Date(2000, 0, 1, 0, 0, 0), new Date(2000, 0, 1, 23, 59, 59)]

function fmtTime(v) {
  if (!v) return '-'
  return String(v).replace('T', ' ').slice(0, 19)
}

/** UA 太长，表格里只给前一段，展开行里看全文 */
function shortUa(v) {
  if (!v) return '-'
  return v.length > 60 ? v.slice(0, 60) + '…' : v
}

function timeParams(state) {
  const [beginTime, endTime] = state.range || []
  return { beginTime: beginTime || undefined, endTime: endTime || undefined }
}

async function loadOp() {
  op.loading = true
  try {
    const resp = await opLogPage({
      page: op.page,
      size: op.size,
      keyword: op.keyword || undefined,
      module: op.module || undefined,
      success: op.success ?? undefined,
      ...timeParams(op)
    })
    op.rows = resp.data?.records || []
    op.total = resp.data?.total || 0
  } catch (e) {
    ElMessage.error(e?.message || '加载操作日志失败')
  } finally {
    op.loading = false
  }
}

async function loadLogin() {
  login.loading = true
  try {
    const resp = await loginLogPage({
      page: login.page,
      size: login.size,
      keyword: login.keyword || undefined,
      success: login.success ?? undefined,
      ...timeParams(login)
    })
    login.rows = resp.data?.records || []
    login.total = resp.data?.total || 0
    login.loaded = true
  } catch (e) {
    ElMessage.error(e?.message || '加载登录日志失败')
  } finally {
    login.loading = false
  }
}

async function loadModules() {
  try {
    const resp = await auditModules()
    moduleOptions.value = resp.data || []
  } catch {
    // 下拉读不到不影响查日志，保持为空即可
  }
}

function onTabChange(name) {
  if (name === 'login' && !login.loaded) loadLogin()
}

function onOpSearch() {
  op.page = 1
  loadOp()
}

function onLoginSearch() {
  login.page = 1
  loadLogin()
}

function onOpReset() {
  op.keyword = ''
  op.module = null
  op.success = null
  op.range = []
  op.page = 1
  loadOp()
}

function onLoginReset() {
  login.keyword = ''
  login.success = null
  login.range = []
  login.page = 1
  loadLogin()
}

onMounted(() => {
  loadOp()
  loadModules()
})
</script>

<template>
  <div class="page">
    <div class="toolbar">
      <div class="titleWrap">
        <el-icon class="titleIcon"><Document /></el-icon>
        <div>
          <div class="title">操作日志</div>
          <div class="sub">管理端写操作与登录行为自动留痕；失败的操作和登录同样记录</div>
        </div>
      </div>
      <div class="actions">
        <el-button :icon="RefreshRight" @click="activeTab === 'op' ? loadOp() : loadLogin()">刷新</el-button>
      </div>
    </div>

    <el-card shadow="never" class="card">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <!-- ================= 操作记录 ================= -->
        <el-tab-pane label="操作记录" name="op">
          <div class="filter-bar">
            <el-form inline class="filter-form" @submit.prevent>
              <el-form-item label="操作人">
                <el-input
                  v-model="op.keyword"
                  placeholder="账号 / 姓名"
                  clearable
                  style="width: 160px"
                  @keyup.enter="onOpSearch"
                  @clear="onOpSearch"
                />
              </el-form-item>
              <el-form-item label="模块">
                <el-select v-model="op.module" placeholder="全部" clearable style="width: 150px" @change="onOpSearch">
                  <el-option v-for="m in moduleOptions" :key="m" :label="m" :value="m" />
                </el-select>
              </el-form-item>
              <el-form-item label="结果">
                <el-select v-model="op.success" placeholder="全部" clearable style="width: 110px" @change="onOpSearch">
                  <el-option label="成功" :value="1" />
                  <el-option label="失败" :value="0" />
                </el-select>
              </el-form-item>
              <el-form-item label="时间">
                <el-date-picker
                  v-model="op.range"
                  type="datetimerange"
                  start-placeholder="开始时间"
                  end-placeholder="结束时间"
                  value-format="YYYY-MM-DD HH:mm:ss"
                  :default-time="defaultTime"
                  style="width: 360px"
                  @change="onOpSearch"
                />
              </el-form-item>
              <el-form-item class="action-buttons">
                <el-button type="primary" @click="onOpSearch">查询</el-button>
                <el-button @click="onOpReset">重置</el-button>
              </el-form-item>
            </el-form>
          </div>

          <el-table v-loading="op.loading" :data="op.rows" stripe class="logTable">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="expand">
                  <div class="kv"><span class="k">请求</span><span class="v mono">{{ row.httpMethod }} {{ row.uri }}</span></div>
                  <div class="kv"><span class="k">参数摘要</span><span class="v mono">{{ row.detail || '（无参数）' }}</span></div>
                  <div v-if="row.errorMsg" class="kv"><span class="k">失败原因</span><span class="v err">{{ row.errorMsg }}</span></div>
                  <div class="kv"><span class="k">浏览器</span><span class="v">{{ row.userAgent || '-' }}</span></div>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="时间" width="165">
              <template #default="{ row }"><span class="mono">{{ fmtTime(row.createTime) }}</span></template>
            </el-table-column>
            <el-table-column label="操作人" min-width="140">
              <template #default="{ row }">
                <div class="person">
                  <span class="pName">{{ row.realName || '-' }}</span>
                  <span class="pUser">{{ row.username || '未知' }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="module" label="模块" width="110" />
            <el-table-column prop="action" label="动作" width="120" />
            <el-table-column label="对象ID" width="90" align="right">
              <template #default="{ row }"><span class="mono">{{ row.targetId || '-' }}</span></template>
            </el-table-column>
            <el-table-column label="结果" width="80">
              <template #default="{ row }">
                <el-tag :type="row.success === 1 ? 'success' : 'danger'" size="small">
                  {{ row.success === 1 ? '成功' : '失败' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="耗时" width="90" align="right">
              <template #default="{ row }"><span class="mono">{{ row.costMs }} ms</span></template>
            </el-table-column>
            <el-table-column label="来源IP" width="135">
              <template #default="{ row }"><span class="mono">{{ row.ip || '-' }}</span></template>
            </el-table-column>
            <template #empty>
              <el-empty description="暂无操作记录；管理端的增删改会自动记录在这里" :image-size="80" />
            </template>
          </el-table>

          <el-pagination
            class="pagination"
            background
            layout="prev, pager, next, sizes, total"
            :total="op.total"
            :current-page="op.page"
            :page-size="op.size"
            :page-sizes="[10, 20, 50, 100]"
            @update:current-page="(p) => { op.page = p; loadOp() }"
            @update:page-size="(s) => { op.size = s; op.page = 1; loadOp() }"
          />
        </el-tab-pane>

        <!-- ================= 登录日志 ================= -->
        <el-tab-pane label="登录日志" name="login">
          <div class="filter-bar">
            <el-form inline class="filter-form" @submit.prevent>
              <el-form-item label="账号">
                <el-input
                  v-model="login.keyword"
                  placeholder="账号 / 姓名"
                  clearable
                  style="width: 160px"
                  @keyup.enter="onLoginSearch"
                  @clear="onLoginSearch"
                />
              </el-form-item>
              <el-form-item label="结果">
                <el-select v-model="login.success" placeholder="全部" clearable style="width: 110px" @change="onLoginSearch">
                  <el-option label="成功" :value="1" />
                  <el-option label="失败" :value="0" />
                </el-select>
              </el-form-item>
              <el-form-item label="时间">
                <el-date-picker
                  v-model="login.range"
                  type="datetimerange"
                  start-placeholder="开始时间"
                  end-placeholder="结束时间"
                  value-format="YYYY-MM-DD HH:mm:ss"
                  :default-time="defaultTime"
                  style="width: 360px"
                  @change="onLoginSearch"
                />
              </el-form-item>
              <el-form-item class="action-buttons">
                <el-button type="primary" @click="onLoginSearch">查询</el-button>
                <el-button @click="onLoginReset">重置</el-button>
              </el-form-item>
            </el-form>
          </div>

          <el-table v-loading="login.loading" :data="login.rows" stripe class="logTable">
            <el-table-column label="时间" width="165">
              <template #default="{ row }"><span class="mono">{{ fmtTime(row.createTime) }}</span></template>
            </el-table-column>
            <el-table-column label="账号" min-width="150">
              <template #default="{ row }">
                <div class="person">
                  <span class="pName">{{ row.username || '-' }}</span>
                  <span class="pUser">{{ row.realName || '' }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="结果" width="80">
              <template #default="{ row }">
                <el-tag :type="row.success === 1 ? 'success' : 'danger'" size="small">
                  {{ row.success === 1 ? '成功' : '失败' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="失败原因" min-width="170">
              <template #default="{ row }">
                <span :class="{ err: row.success !== 1 }">{{ row.success === 1 ? '-' : (row.failReason || '-') }}</span>
              </template>
            </el-table-column>
            <el-table-column label="来源IP" width="135">
              <template #default="{ row }"><span class="mono">{{ row.ip || '-' }}</span></template>
            </el-table-column>
            <el-table-column label="浏览器" min-width="200">
              <template #default="{ row }">
                <el-tooltip :content="row.userAgent" placement="top" :disabled="!row.userAgent">
                  <span class="ua">{{ shortUa(row.userAgent) }}</span>
                </el-tooltip>
              </template>
            </el-table-column>
            <template #empty>
              <el-empty description="暂无登录记录；登录成功与失败都会记录在这里" :image-size="80" />
            </template>
          </el-table>

          <el-pagination
            class="pagination"
            background
            layout="prev, pager, next, sizes, total"
            :total="login.total"
            :current-page="login.page"
            :page-size="login.size"
            :page-sizes="[10, 20, 50, 100]"
            @update:current-page="(p) => { login.page = p; loadLogin() }"
            @update:page-size="(s) => { login.size = s; login.page = 1; loadLogin() }"
          />
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <el-alert type="info" :closable="false" class="notice">
      <template #title>关于这份日志</template>
      <ul class="ruleList">
        <li><b>记录范围</b>：管理端的增删改操作、登录成功与失败（含验证码错误、失败锁定）；查询不记录，手机端访客登记见工单自身的流转日志。</li>
        <li><b>敏感信息已脱敏</b>：参数摘要里的口令、密钥、验证码一律以 *** 存储，日志不会成为第二个泄密点。</li>
        <li><b>只读</b>：不提供手工删改；超过保留期（默认 180 天）的记录由系统每天凌晨自动清理。</li>
      </ul>
    </el-alert>
  </div>
</template>

<style scoped>
.page {
  padding: 18px;
}

.toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.titleWrap {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.titleIcon {
  font-size: 22px;
  color: var(--g-text);
  margin-top: 2px;
}

.title {
  font-size: 18px;
  font-weight: 900;
  color: var(--g-text);
}

.sub {
  font-size: 12px;
  color: var(--g-text-muted);
  margin-top: 2px;
}

.actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card {
  border-radius: var(--g-radius-md);
}

.filter-bar {
  margin-bottom: 4px;
}

.filter-form :deep(.el-form-item) {
  margin-bottom: 10px;
}

.action-buttons {
  margin-left: 0;
}

.logTable {
  width: 100%;
}

.mono {
  font-family: var(--g-font-mono);
  font-size: 12.5px;
}

.person {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.pName {
  font-weight: 700;
  color: var(--g-text);
}

.pUser {
  font-size: 12px;
  color: var(--g-text-muted);
}

.err {
  color: var(--g-danger, #c45656);
}

.ua {
  font-size: 12px;
  color: var(--g-text-muted);
}

.expand {
  padding: 10px 16px 10px 48px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kv {
  display: flex;
  gap: 10px;
  font-size: 12.5px;
  line-height: 1.6;
}

.kv .k {
  flex: 0 0 64px;
  color: var(--g-text-faint);
}

.kv .v {
  color: var(--g-text-secondary);
  word-break: break-all;
}

.notice {
  margin-top: 12px;
}

.ruleList {
  margin: 4px 0 0;
  padding-left: 18px;
  font-size: 12.5px;
  line-height: 1.8;
  color: var(--g-text-secondary);
}

.pagination {
  margin-top: 14px;
  justify-content: flex-end;
}
</style>