<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchMyTickets, rememberTicket, removeDeviceTicket } from '../../api/ticketPublic'
import { forgetTicket, listTickets } from '../../utils/ticketVault'
import './mobile.css'

const router = useRouter()
const back = router.options.history.state?.back
const formPath = back && router.resolve(back).name === 'm-form' ? back : ''
const lastChannel = (() => {
  try { return localStorage.getItem('last_ticket_channel') || '' } catch { return '' }
})()
const newTicketPath = computed(() => formPath || (lastChannel ? `/m/${lastChannel}` : ''))
const tickets = ref([])
const filter = ref('all')
const refreshing = ref(false)
const removing = ref(false)
const listError = ref('')
const showLookup = ref(false)
const ticketNo = ref('')
const accessToken = ref('')
const errorMsg = ref('')
const checking = ref(false)
const noInput = ref(null)
const busy = computed(() => refreshing.value || removing.value || checking.value)
let disposed = false

const groups = [
  { key: 'all', label: '全部' },
  { key: 'active', label: '进行中' },
  { key: 'confirm', label: '待确认' },
  { key: 'ended', label: '已结束' }
]

function groupOf(status) {
  if (status === 0 || status === 10) return 'active'
  if (status === 20) return 'confirm'
  if ([30, 40, 50].includes(status)) return 'ended'
  return ''
}

const counts = computed(() => {
  const result = { all: tickets.value.length, active: 0, confirm: 0, ended: 0 }
  for (const item of tickets.value) {
    if (item.group) result[item.group]++
  }
  return result
})


const visibleTickets = computed(() => filter.value === 'all' ? tickets.value
  : tickets.value.filter(item => item.group === filter.value))

async function loadList() {
  const { data } = await fetchMyTickets()
  tickets.value = data.map(item => ({ ...item, group: groupOf(item.status) }))
  if (!counts.value[filter.value]) filter.value = 'all'
}

async function refresh() {
  if (busy.value) return
  refreshing.value = true
  listError.value = ''
  try {
    await loadList()
    // 旧标签页可能仍有逐单凭证。串行验证，避免首次签发的浏览器凭证互相覆盖。
    const saved = listTickets()
    const known = new Set(tickets.value.map(item => item.ticketNo))
    let changed = false
    for (const item of saved) {
      if (disposed) return
      if (known.has(item.ticketNo)) {
        forgetTicket(item.ticketNo)
        continue
      }
      try {
        await rememberTicket(item.ticketNo, item.accessToken)
        changed = true
      } catch {
        listError.value = '部分旧工单未能恢复，请稍后重试或使用找回凭证。'
      }
    }
    if (changed && !disposed) {
      await loadList()
      const linked = new Set(tickets.value.map(item => item.ticketNo))
      for (const item of saved) {
        if (linked.has(item.ticketNo)) forgetTicket(item.ticketNo)
        else if (!listError.value) listError.value = '未能记住工单，请允许此网站使用 Cookie 后重试。'
      }
    }
  } catch {
    listError.value = '工单列表加载失败，请检查网络后重试。'
  } finally {
    refreshing.value = false
  }
}

onMounted(refresh)
onUnmounted(() => { disposed = true })

function openDetail(no) {
  router.push({ name: 'm-ticket', params: { ticketNo: no } })
}

function openNewTicket() {
  if (newTicketPath.value) router.push(newTicketPath.value)
  else listError.value = '请先扫描登记二维码获取登记入口。'
}

async function removeSaved(item) {
  if (busy.value || !window.confirm(`从此浏览器移除 ${item.ticketNo}？工单仍会保留，恢复时需使用找回凭证。`)) return
  removing.value = true
  try {
    await removeDeviceTicket(item.ticketNo)
    forgetTicket(item.ticketNo)
    tickets.value = tickets.value.filter(t => t.ticketNo !== item.ticketNo)
    if (!counts.value[filter.value]) filter.value = 'all'
  } catch {
    listError.value = '移除失败，请稍后重试。'
  } finally {
    removing.value = false
  }
}

async function toggleLookup() {
  showLookup.value = !showLookup.value
  errorMsg.value = ''
  ticketNo.value = ''
  accessToken.value = ''
  window.scrollTo(0, 0)
  await nextTick()
  if (showLookup.value) noInput.value?.focus()
}

async function lookup() {
  if (busy.value) return
  errorMsg.value = ''
  const no = ticketNo.value.trim().toUpperCase()
  if (!/^ST\d{6,14}$/.test(no)) {
    errorMsg.value = '请输入完整单号，例如 ST100001'
    return
  }
  if (tickets.value.some(item => item.ticketNo === no)) return openDetail(no)
  if (!accessToken.value.trim()) {
    errorMsg.value = '请输入登记时保存的查询密码'
    return
  }
  checking.value = true
  try {
    await rememberTicket(no, accessToken.value.trim())
    await loadList()
    if (!tickets.value.some(item => item.ticketNo === no)) {
      errorMsg.value = '请允许此网站使用 Cookie 后重试。'
      return
    }
    forgetTicket(no)
    if (!disposed) openDetail(no)
  } catch (e) {
    errorMsg.value = e?.message || '找回失败，请核对单号和查询密码'
  } finally {
    checking.value = false
  }
}
</script>

<template>
  <div class="m-shell">
    <header class="m-topbar">
      <h1>我的工单</h1>
      <div class="m-topbar-links">
      <button class="m-link action" type="button" @click="openNewTicket">＋ 登记新工单</button>
      <button class="m-link action" type="button" :disabled="checking"
              :aria-expanded="showLookup" aria-controls="lookup" @click="toggleLookup()">
        <svg v-if="!showLookup" width="18" height="18" viewBox="0 0 24 24" fill="none"
             stroke="currentColor" stroke-width="2" aria-hidden="true">
          <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
        </svg>
        {{ showLookup ? '收起查询' : '找回旧工单' }}
      </button></div>
    </header>

    <main class="m-body">
      <div v-if="listError" class="m-error" role="alert">
        {{ listError }}
        <button type="button" class="action primary" :disabled="busy" @click="refresh">重试</button>
      </div>
      <div v-if="refreshing && !tickets.length" class="empty" role="status">正在获取我的工单…</div>
      <div v-else-if="!tickets.length && !showLookup && !listError" class="empty m-card">
        <svg width="52" height="52" viewBox="0 0 48 48" fill="none" stroke="currentColor"
             stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <rect x="9" y="6" width="30" height="36" rx="5" fill="var(--card)"/>
          <path d="M16 16h16M16 23h10M16 32h4m5 0h1m5 0h1"/>
        </svg>
        <h2>此浏览器暂无工单</h2>
        <div>登记后，再次打开这里就能查看进度。</div>
        <button class="action primary" type="button" @click="openNewTicket">返回登记</button>
      </div>

      <form v-if="showLookup" id="lookup" class="m-card" @submit.prevent="lookup">
        <h2>找回旧工单</h2>
        <p class="m-hint">仅在换浏览器、清除数据或找回旧记录时需要。验证后，此浏览器可直接查看和操作该工单。</p>
        <div class="m-field">
          <label class="m-label" for="q-no">工单号</label>
          <input id="q-no" ref="noInput" v-model="ticketNo" class="m-input" maxlength="24"
                 placeholder="例如 ST100001" autocapitalize="characters" autocomplete="off" :disabled="checking">
        </div>
        <div class="m-field">
          <label class="m-label" for="q-auth">查询密码</label>
          <input id="q-auth" v-model="accessToken" class="m-input" type="password"
                 maxlength="64" placeholder="登记时的 6 位密码或旧版查询码" autocomplete="off" :disabled="checking">
        </div>
        <div v-if="errorMsg" class="m-error" role="alert">{{ errorMsg }}</div>
        <button class="m-btn" :disabled="checking">{{ checking ? '正在找回…' : '找回并查看' }}</button>
      </form>

      <template v-if="tickets.length">
        <nav class="filters" aria-label="工单状态">
          <button v-for="group in groups" :key="group.key" type="button" :aria-pressed="filter === group.key"
                  @click="filter = group.key">
            {{ group.label }} <span>{{ counts[group.key] }}</span>
          </button>
        </nav>
        <div class="toolbar">
          <span>本浏览器 · 最近更新优先</span>
          <button class="action" type="button" :disabled="busy" @click="refresh">
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M21 4v6h-6M21 10a9 9 0 1 0-2 8"/>
            </svg>
            {{ refreshing ? '更新中' : '刷新' }}
          </button>
        </div>

        <article v-for="item in visibleTickets" :key="item.ticketNo" class="m-card ticket"
                 :class="{ done: [30, 40].includes(item.status), confirm: item.status === 20 }">
          <button type="button" class="summary" @click="openDetail(item.ticketNo)">
            <span class="row">
              <span class="number">{{ item.ticketNo }}</span>
              <span class="m-status" :class="{ 's-wait': item.status === 0, processing: item.status === 10 }">
                {{ item.statusName }}
              </span>
            </span>
            <strong>{{ item.title || '问题登记' }}</strong>
            <span v-if="item.progress" class="progress">{{ item.progress }}</span>
          </button>
          <div class="row foot">
            <time v-if="item.updated">{{ item.updated.slice(0, 16) }}</time>
            <button type="button" class="action remove" :disabled="busy" :aria-label="'移除 ' + item.ticketNo" @click="removeSaved(item)">移除</button>
            <button type="button" class="action primary" @click="openDetail(item.ticketNo)">
              {{ item.status === 20 ? '去确认' : '查看详情' }}
              <svg width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="currentColor"
                   stroke-width="1.8" aria-hidden="true"><path d="m5 3 5 5-5 5"/></svg>
            </button>
          </div>
        </article>
        <div v-if="!visibleTickets.length" class="empty" role="status">
          {{ refreshing ? '正在更新进度…' : '暂无该状态的工单' }}
          <button class="action primary" type="button" @click="filter = 'all'">查看全部</button>
        </div>
      </template>

      <footer>
        <div v-if="!newTicketPath">如需登记新工单，请扫描登记二维码。</div>
        免密有效期一年，共用设备请及时移除工单。
      </footer>
    </main>
  </div>
</template>

<style scoped>
:where(button:not(.m-btn)) {
  font: inherit;
  color: inherit;
  background: none;
  border: 0;
  padding: 0;
  cursor: pointer;
}
button:disabled { cursor: default; }
.action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-height: 44px;
  padding: 0 4px;
  font-size: 14px;
  white-space: nowrap;
  text-decoration: none;
}
.m-link, .primary { color: var(--accent-deep); font-weight: 600; }
h2 { margin: 0 0 12px; font-size: 18px; color: var(--ink); }
.empty, footer {
  text-align: center;
  color: var(--ink-soft);
  font-size: 14px;
  padding: 24px 0;
}
.empty svg { color: var(--accent); margin-bottom: 8px; }
.empty h2 { margin-bottom: 4px; }
.empty .action { display: flex; margin: 8px auto; }
footer { padding-top: 4px; font-size: 13px; line-height: 1.9; }
footer .action { display: flex; }
.filters, .toolbar, .row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.filters {
  background: var(--card);
  padding: 4px;
  gap: 0;
  border-radius: var(--radius);
  box-shadow: var(--shadow-sm);
}
.filters button {
  flex: 1 auto;
  min-height: 44px;
  font-size: clamp(13px, 3.7vw, 16px);
  border-radius: var(--radius-sm);
}
.filters span { font-size: .9em; font-variant-numeric: tabular-nums; }
.filters [aria-pressed="true"] { background: var(--ink); color: var(--card); font-weight: 600; }
.toolbar, .foot { font-size: 13px; color: var(--ink-soft); }
.toolbar { padding: 2px 4px; }
.ticket { padding: 0 14px; border-left: 4px solid var(--ink-muted); }
.ticket.done { border-left-color: var(--ok); }
.ticket.confirm { border-left-color: var(--accent); }
.done .m-status { color: var(--ok); background: var(--ok-soft); }
.summary { display: block; width: 100%; padding: 14px 0 12px; text-align: left; }
.number {
  font: 600 14px/1.4 ui-monospace, SFMono-Regular, Consolas, monospace;
  color: var(--ink-soft);
  overflow-wrap: anywhere;
}
.m-status { flex-shrink: 0; padding: 4px 9px; }
.m-status.s-wait { color: var(--ink-soft); }
.m-status.processing { color: var(--warn); background: var(--warn-soft); }
strong, .progress {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  overflow-wrap: anywhere;
  margin-top: 6px;
}
strong { font-size: 18px; line-height: 1.45; }
.progress { color: var(--ink-soft); font-size: 14px; }
.foot { border-top: 1px dashed var(--line); font-variant-numeric: tabular-nums; }
.remove { margin-left: auto; min-width: 44px; font-size: 13px; }
@media (max-width: 360px) {
  .ticket { padding: 0 10px; }
  .foot { gap: 0; font-size: 12px; }
  .foot .action { padding: 0; font-size: 13px; }
}
</style>
