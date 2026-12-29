<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter, RouterView } from 'vue-router'
import { HomeFilled, Document, OfficeBuilding, UserFilled, Tickets, Postcard, CollectionTag, FolderOpened, Bell, Setting, DataBoard, Notebook, PieChart, TrendCharts, EditPen, Fold, Expand, Close, Microphone, Mute, Key, Avatar, View as ViewIcon, Lock, Files, Connection, DocumentCopy, Calendar, Finished } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { can, clearProfile, ensurePermissions, ensureProfile, roleLabel } from '../utils/auth'
import { workRecordTransferAccept, workRecordTransferPending, workRecordTransferReject } from '../api/work'
import { ticketPendingCount } from '../api/ticket'
import { changePassword, logout as logoutApi } from '../api/auth'
import {
  announceText,
  bindSpeechKeepAlive,
  isVoiceAlertEnabled,
  REPEAT_MS,
  setVoiceAlertEnabled,
  shouldAnnounceIncrease,
  speakTicketAlert,
  stopTicketAlert,
  unlockSpeech
} from '../utils/ticketVoiceAlert'

const router = useRouter()
const route = useRoute()

const loading = ref(true)
const errorMsg = ref('')
const user = ref(null)
const isSiderCollapsed = ref(localStorage.getItem('siderCollapsed') === 'true')
// 窄屏下二级侧栏改为抽屉，由标签栏按钮和顶部一级导航配合打开
const mobileSiderOpen = ref(false)
const siderEl = ref(null)
const mobileSiderBtnRef = ref(null)

// 打开抽屉时把焦点移到当前二级入口，键盘用户不用从页面内容里绕一圈
function setMobileSiderOpen(open) {
  mobileSiderOpen.value = open
  if (!open) return
  nextTick(() => {
    const target = siderEl.value?.querySelector('.navItem.active') || siderEl.value?.querySelector('.navItem')
    target?.focus()
  })
}

function closeMobileSider(restoreFocus = false) {
  if (!mobileSiderOpen.value) return
  mobileSiderOpen.value = false
  if (restoreFocus) {
    nextTick(() => mobileSiderBtnRef.value?.focus())
  }
}

// Tab 管理系统
const tabs = ref([
  { path: '/home', label: '首页', closable: false }
])
const activeTab = ref('/home')

function toggleSider() {
  isSiderCollapsed.value = !isSiderCollapsed.value
  localStorage.setItem('siderCollapsed', isSiderCollapsed.value)
}

const displayName = computed(() => user.value?.realName || user.value?.username || '用户')
const passwordDialogVisible = ref(false)
const passwordSubmitting = ref(false)
const passwordForm = ref({ currentPassword: '', newPassword: '', confirmPassword: '' })

function openPasswordDialog() {
  passwordForm.value = { currentPassword: '', newPassword: '', confirmPassword: '' }
  passwordDialogVisible.value = true
}

async function submitPasswordChange() {
  const form = passwordForm.value
  if (!form.currentPassword || !form.newPassword || !form.confirmPassword) {
    ElMessage.warning('请完整填写密码')
    return
  }
  if (form.newPassword !== form.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  if (!/^(?=.*[A-Za-z])(?=.*\d)\S{8,64}$/.test(form.newPassword)) {
    ElMessage.warning('密码须为8~64位且同时包含字母和数字，不能含空格')
    return
  }
  passwordSubmitting.value = true
  try {
    await changePassword(form)
    passwordDialogVisible.value = false
    ElMessage.success('密码已修改，请重新登录')
    logout()
  } catch (e) {
    ElMessage.error(e?.message || '修改密码失败')
  } finally {
    passwordSubmitting.value = false
  }
}

// 菜单项映射，用于获取标签名称
const menuLabelMap = {}
// roles 是代码内置下限（权限配置读不到时兜底），permission 是「权限设置」里可调的那道门槛。
// 两者都写是因为二者语义一致（最低角色），但 permission 的值由管理员配置，可能高于内置下限。
const menuSections = [
  {
    key: 'daily',
    label: '日常',
    icon: Calendar,
    items: [
      { path: '/home', label: '首页', icon: HomeFilled },
      { path: '/board', label: '看板', icon: ViewIcon },
      { path: '/work-records', label: '工作记录', icon: EditPen },
      // 工单详情归到受理台，保证进入详情后仍能看出当前位置
      { path: '/tickets', label: '问题受理', icon: Tickets, activePrefixes: ['/tickets/'] },
      // 日常巡检：入口指向今日填写页，记录页归到同一入口保持高亮；
      // 前缀不能写 /inspection/，否则系统管理下的模板维护页也会被这里抢先匹配
      { path: '/inspection/today', label: '日常巡检', icon: Finished, activePrefixes: ['/inspection/records'] }
    ]
  },
  {
    key: 'database-ops',
    label: '数据库运维',
    description: '数据库文档、SQL 与凭据管理',
    icon: DataBoard,
    items: [
      { path: '/db-doc/catalog', label: '表结构目录', icon: Files },
      { path: '/db-doc/parse', label: 'SQL 分析', icon: EditPen, roles: ['DEPT_ADMIN'], permission: 'dbDoc.manage' },
      { path: '/db-doc/systems', label: '系统与库用户', icon: Connection, roles: ['DEPT_ADMIN'], permission: 'dbDoc.manage' },
      // SQL 分析详情归到分析记录，避免详情页在二级导航里失去高亮
      { path: '/db-doc/list', label: '分析记录', icon: Document, activePrefixes: ['/db-doc/detail/'] },
      { path: '/sql-snippets', label: '常用 SQL', icon: DocumentCopy },
      { path: '/credential', label: '凭据保管库', icon: Lock, roles: ['ADMIN'], permission: 'credential.manage' }
    ]
  },
  {
    key: 'contracts',
    label: '合同管理',
    description: '合同与供应商台账',
    icon: Notebook,
    items: [
      { path: '/contract/list', label: '合同列表', icon: Document, activePrefixes: ['/contract/edit', '/contract/detail/', '/contract/payment/'] },
      { path: '/supplier/list', label: '供应商管理', icon: OfficeBuilding, activePrefixes: ['/supplier/edit'] }
    ]
  },
  {
    key: 'reports',
    label: '报表统计',
    description: '工作量统计',
    icon: PieChart,
    items: [
      { path: '/reports/workload-category', label: '工作量统计', tabLabel: '工作量分类统计', icon: PieChart }
      ,{ path: '/reports/ticket-satisfaction', label: '满意度统计', icon: TrendCharts }
    ]
  },
  {
    key: 'admin',
    label: '系统管理',
    icon: Setting,
    items: [
      {
        label: '系统管理',
        icon: Setting,
        children: [
          { path: '/depts', label: '科室管理', icon: FolderOpened, roles: ['ADMIN'], permission: 'dept.manage' },
          { path: '/users', label: '员工管理', icon: UserFilled, roles: ['ADMIN'], permission: 'user.manage' },
          { path: '/user-roles', label: '人员角色设置', icon: Avatar, roles: ['ADMIN'], permission: 'user.manage' },
          { path: '/work-categories', label: '工作分类维护', icon: CollectionTag, roles: ['DEPT_ADMIN'], permission: 'workCategory.manage' },
          { path: '/inspection/templates', label: '巡检模板维护', icon: CollectionTag, roles: ['DEPT_ADMIN'], permission: 'inspection.manage' },
          { path: '/ticket-channels', label: '登记渠道维护', icon: Postcard, roles: ['DEPT_ADMIN'], permission: 'ticketChannel.manage' },
          { path: '/sys-configs', label: '参数配置', icon: Setting, roles: ['ADMIN'], permission: 'sysConfig.manage' },
          { path: '/permissions', label: '权限设置', icon: Key, roles: ['ADMIN'], permission: 'permission.manage' },
          // 审计日志固定 ADMIN，不挂权限点，与路由守卫口径一致
          { path: '/audit-logs', label: '操作日志', icon: Document, roles: ['ADMIN'] }
        ]
      }
    ]
  }
]

// 按权限点过滤菜单：子项全被过滤掉的分组一起隐藏，避免出现空的「系统管理」壳子
function filterMenuByPermission(items) {
  return items
    .map((item) => (item.children ? { ...item, children: filterMenuByPermission(item.children) } : item))
    .filter((item) => (item.children ? item.children.length > 0 : can(item.permission, item.roles)))
}

const visibleSections = computed(() =>
  menuSections
    .map((section) => ({ ...section, items: filterMenuByPermission(section.items) }))
    .filter((section) => section.items.length > 0)
)

// 扁平化菜单并构建映射（用未过滤的全量，已打开的 Tab 才能拿到标签）
function flattenMenu(items) {
  items.forEach(item => {
    if (item.children) {
      flattenMenu(item.children)
    } else if (item.path) {
      menuLabelMap[item.path] = item.tabLabel || item.label
    }
  })
}
menuSections.forEach((section) => flattenMenu(section.items))

// 把详情、编辑等子路由归到对应的二级入口，侧栏高亮和当前一级分组都靠它判断
function itemMatchesPath(item, path) {
  if (item.path === path) return true
  return (item.activePrefixes || []).some((prefix) => {
    if (prefix.endsWith('/')) return path.startsWith(prefix)
    return path === prefix || path.startsWith(`${prefix}/`)
  })
}

function findMenuPathByRoute(items, path) {
  for (const item of items) {
    if (item.children) {
      const childPath = findMenuPathByRoute(item.children, path)
      if (childPath) return childPath
    } else if (itemMatchesPath(item, path)) {
      return item.path
    }
  }
  return ''
}

function resolveActiveMenuPath(path) {
  for (const section of menuSections) {
    const matched = findMenuPathByRoute(section.items, path)
    if (matched) return matched
  }
  return path
}

function sectionContainsPath(section, targetPath) {
  return Boolean(targetPath) && Boolean(findMenuPathByRoute(section.items, targetPath))
}

function firstMenuPath(section) {
  for (const item of section.items) {
    if (item.children) {
      const childPath = firstMenuPath({ items: item.children })
      if (childPath) return childPath
    } else if (item.path) {
      return item.path
    }
  }
  return ''
}

function sectionLinkCount(section) {
  return section.items.reduce((total, item) => {
    if (item.children) return total + item.children.length
    return item.path ? total + 1 : total
  }, 0)
}

const activeMenuPath = computed(() => resolveActiveMenuPath(route.path))
const activeSection = computed(() => {
  return visibleSections.value.find((section) => sectionContainsPath(section, activeMenuPath.value))
    || visibleSections.value[0]
    || null
})

// 记住每个一级分组上次停留的页面，切回来时不会总被扔回第一个入口
const lastPathBySection = new Map()
watch([activeSection, activeMenuPath], ([section, path]) => {
  if (section && path) lastPathBySection.set(section.key, path)
}, { immediate: true })

function switchTab(path) {
  mobileSiderOpen.value = false
  activeTab.value = path
  if (route.path === path) return
  router.push(path)
}

function selectPrimarySection(section) {
  if (activeSection.value?.key === section.key) {
    if (window.matchMedia('(max-width: 900px)').matches) {
      setMobileSiderOpen(!mobileSiderOpen.value)
    }
    return
  }
  const remembered = lastPathBySection.get(section.key)
  const targetPath = remembered && sectionContainsPath(section, remembered)
    ? remembered
    : firstMenuPath(section)
  if (targetPath) switchTab(targetPath)
}

function closeTab(path, event) {
  event.stopPropagation()
  const index = tabs.value.findIndex(t => t.path === path)
  if (index > -1) {
    tabs.value.splice(index, 1)
    if (activeTab.value === path) {
      const newActive = tabs.value[Math.max(0, index - 1)]
      if (newActive) {
        activeTab.value = newActive.path
        router.push(newActive.path)
      }
    }
  }
}

// 路由是唯一位置来源：顶部 Tab、顶部一级导航和侧边二级导航都跟随它同步
watch(
  () => route.path,
  (path) => {
    if (!path) return
    if (!tabs.value.find(t => t.path === path)) {
      const label = menuLabelMap[path] || route.meta?.label || path
      tabs.value.push({ path, label, closable: path !== '/home' })
    }
    activeTab.value = path
    mobileSiderOpen.value = false
  },
  { immediate: true }
)

function handleGlobalKeydown(event) {
  if (event.key === 'Escape' && mobileSiderOpen.value) {
    closeMobileSider(true)
  }
}

async function loadMe() {
  loading.value = true
  errorMsg.value = ''
  // 走 utils/auth 的共享档案：路由守卫、各页面的按钮收口读的是同一份，
  // 免得「守卫以为他是管理员、菜单以为他不是」这种两边不一致
  const profile = await ensureProfile(true)
  // 权限点门槛和档案一起刷新：管理员刚调严某项，刷新页面就能看到菜单收掉
  await ensurePermissions(true)
  user.value = profile
  if (!profile) {
    errorMsg.value = '加载用户信息失败，请重新登录'
  } else if (profile.roleStale) {
    // 角色在登录后被管理员调整过：本次仍按旧角色生效，必须说清楚，否则用户只觉得入口莫名少了
    ElMessage.warning('账号角色已由管理员调整，退出重新登录后生效')
  }
  loading.value = false
}

const transferPopoverVisible = ref(false)
const pendingTransferCount = ref(0)
const pendingTransferRecords = ref([])
let transferPollTimer = null

async function loadPendingTransfers() {
  try {
    const resp = await workRecordTransferPending({ limit: 5 })
    pendingTransferCount.value = resp?.data?.count ?? 0
    pendingTransferRecords.value = resp?.data?.records ?? []
  } catch (e) {
    // 首页提醒不阻断主流程
  }
}

// 手机端登记上来的待受理问题
const pendingTicketCount = ref(0)
// 播报明细：哪个科室的哪类问题，由 pending-count 顺带下发，没有就退回笼统播报
const pendingTicketBriefs = ref([])
const voiceAlertOn = ref(isVoiceAlertEnabled())
let lastPendingTicketCount = null
let speechUnlocked = false
let lastSpokenAt = 0
let unbindSpeechKeepAlive = null
let voiceRepeatTimer = null

function speakPendingNow() {
  const n = pendingTicketCount.value
  if (!voiceAlertOn.value || n <= 0) return false
  lastSpokenAt = Date.now()
  return speakTicketAlert(announceText(n, pendingTicketBriefs.value))
}

function speakPendingIfDue() {
  if (!voiceAlertOn.value || pendingTicketCount.value <= 0) return
  if (lastSpokenAt && Date.now() - lastSpokenAt < REPEAT_MS) return
  speakPendingNow()
}

async function loadPendingTickets() {
  try {
    const resp = await ticketPendingCount()
    const n = resp?.data?.deptPending ?? 0
    const prev = lastPendingTicketCount
    lastPendingTicketCount = n
    pendingTicketCount.value = n
    pendingTicketBriefs.value = Array.isArray(resp?.data?.pendingBriefs) ? resp.data.pendingBriefs : []
    if (n <= 0) {
      lastSpokenAt = 0
      return
    }
    if (voiceAlertOn.value && shouldAnnounceIncrease(prev, n)) {
      speakPendingNow()
    }
  } catch (e) {
    // 账号没绑科室时后端会直接拒绝，静默处理
  }
}

function unlockSpeechOnce(e) {
  if (speechUnlocked) return
  if (e?.target?.closest?.('[data-voice-toggle]')) return
  speechUnlocked = true
  if (!speakPendingNow()) {
    unlockSpeech()
  }
}

function toggleVoiceAlert() {
  voiceAlertOn.value = !voiceAlertOn.value
  setVoiceAlertEnabled(voiceAlertOn.value)
  if (voiceAlertOn.value) {
    speechUnlocked = true
    if (!speakPendingNow()) {
      speakTicketAlert('语音提醒已开启，有待接收任务时每分钟播报')
    }
  } else {
    stopTicketAlert()
    ElMessage.info('已关闭语音提醒')
  }
}

function refreshNotices() {
  loadPendingTransfers()
  loadPendingTickets()
}

async function acceptTransfer(row) {
  try {
    await workRecordTransferAccept(row.id)
    ElMessage.success('已接受')
    await loadPendingTransfers()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

async function rejectTransfer(row) {
  try {
    const res = await ElMessageBox.prompt('请输入拒绝理由（可选）', '拒绝转移', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      inputValue: ''
    })
    await workRecordTransferReject(row.id, { reply: res.value })
    ElMessage.success('已拒绝')
    await loadPendingTransfers()
  } catch (e) {
    if (e && typeof e === 'object' && 'message' in e) {
      const msg = e?.message
      if (msg) {
        ElMessage.error(msg)
      }
    }
  }
}

async function logout() {
  stopTicketAlert()
  // 先让服务端吊销 token 并作废保持登录 Cookie，否则清完本地一刷新又自动登回来。
  // 网络失败也照样清本地退出，不能把用户困在登录态里
  try {
    await logoutApi()
  } catch {
    // 忽略：登出接口幂等，失败不阻断本地清理
  }
  sessionStorage.removeItem('access_token')
  // 清掉共享档案，否则换账号登录时可能短暂沿用上一个用户的角色菜单
  clearProfile()
  router.replace('/login')
}

// 被路由守卫弹回来的（直接敲 URL 进了无权页面）：提示一次后把 denied 参数清掉。
// 已经在首页时 HomeView 不会重新挂载，只靠 onMounted 会漏提示，所以再加一个 watch。
function notifyDenied() {
  if (typeof route.query.denied !== 'string') return
  ElMessage.warning('当前角色无权访问该页面')
  router.replace({ path: route.path })
}

watch(() => route.query.denied, notifyDenied)

onMounted(async () => {
  await loadMe()
  notifyDenied()
  await loadPendingTransfers()
  await loadPendingTickets()
  transferPollTimer = setInterval(refreshNotices, 30000)
  voiceRepeatTimer = setInterval(speakPendingIfDue, REPEAT_MS)
  unbindSpeechKeepAlive = bindSpeechKeepAlive()
  window.addEventListener('pointerdown', unlockSpeechOnce, { once: true })
  window.addEventListener('keydown', handleGlobalKeydown)
})

onUnmounted(() => {
  stopTicketAlert()
  window.removeEventListener('pointerdown', unlockSpeechOnce)
  window.removeEventListener('keydown', handleGlobalKeydown)
  if (unbindSpeechKeepAlive) {
    unbindSpeechKeepAlive()
    unbindSpeechKeepAlive = null
  }
  if (voiceRepeatTimer) {
    clearInterval(voiceRepeatTimer)
    voiceRepeatTimer = null
  }
  if (transferPollTimer) {
    clearInterval(transferPollTimer)
    transferPollTimer = null
  }
})
</script>

<template>
  <div class="layout">
    <!-- 顶部栏：品牌、一级导航与用户信息放在同一行 -->
    <header class="topbar">
      <div class="topLeft">
        <div class="brandMark">W</div>
        <div class="brandName">医信运维系统</div>
      </div>

      <!-- 顶部一级导航：负责在「日常 / 资料 / 管理」之间切换 -->
      <nav class="primaryNav" aria-label="一级导航">
        <div class="primaryNavInner">
          <button
            v-for="section in visibleSections"
            :key="section.key"
            type="button"
            class="primaryTab"
            :class="{ active: activeSection?.key === section.key }"
            :aria-current="activeSection?.key === section.key ? 'page' : undefined"
            :title="`${section.label}：${section.description}`"
            @click="selectPrimarySection(section)"
          >
            <el-icon class="primaryIcon"><component :is="section.icon" /></el-icon>
            <span class="primaryLabel">{{ section.label }}</span>
          </button>
        </div>
      </nav>

      <div class="topRight">
        <el-badge :value="pendingTicketCount" :hidden="pendingTicketCount === 0" class="noticeBadge">
          <el-button class="iconBtn" :icon="Tickets" circle title="待受理的问题登记" @click="switchTab('/tickets')" />
        </el-badge>
        <el-button
          data-voice-toggle="1"
          class="iconBtn"
          :class="{ voiceOn: voiceAlertOn }"
          circle
          :title="voiceAlertOn ? '关闭语音提醒' : '开启语音提醒'"
          @click="toggleVoiceAlert"
        >
          <el-icon><component :is="voiceAlertOn ? Microphone : Mute" /></el-icon>
        </el-button>

        <el-popover v-model:visible="transferPopoverVisible" placement="bottom-end" :width="360" trigger="click">
          <template #reference>
            <el-badge :value="pendingTransferCount" :hidden="pendingTransferCount === 0" class="noticeBadge">
              <el-button class="iconBtn" :icon="Bell" circle />
            </el-badge>
          </template>

          <div class="transferPanel">
            <div class="panelTitle">任务转移</div>
            <div v-if="pendingTransferRecords.length === 0" class="empty">暂无待处理</div>
            <div v-else class="list">
              <div v-for="row in pendingTransferRecords" :key="row.id" class="item">
                <div class="metaLine">
                  <div class="id">#{{ row.id }}</div>
                  <div class="time">{{ row.createTime || '' }}</div>
                </div>
                <div class="desc">{{ row.reason || '（无原因）' }}</div>
                <div class="actions">
                  <el-button size="small" type="primary" @click="acceptTransfer(row)">接受</el-button>
                  <el-button size="small" @click="rejectTransfer(row)">拒绝</el-button>
                </div>
              </div>
            </div>
          </div>
        </el-popover>

        <div class="status" v-if="loading">加载中…</div>
        <div class="status error" v-else-if="errorMsg">{{ errorMsg }}</div>
        <div class="userChip" v-else>
          <span class="avatar">{{ displayName[0] }}</span>
          <span class="name">{{ displayName }}</span>
          <!-- 角色标签：多人共用一套系统，看不出自己的身份最容易误判「功能坏了」 -->
          <span class="roleTag" :class="'role-' + (user && user.role ? user.role : 'USER')">{{ roleLabel }}</span>
        </div>
        <el-button class="passwordBtn" text @click="openPasswordDialog">修改密码</el-button>
        <el-button class="logoutBtn" text @click="logout">退出</el-button>
      </div>
    </header>

    <el-dialog v-model="passwordDialogVisible" title="修改密码" width="420px" destroy-on-close>
      <el-form :model="passwordForm" label-width="100px" @submit.prevent="submitPasswordChange">
        <el-form-item label="原密码">
          <el-input v-model="passwordForm.currentPassword" type="password" show-password autocomplete="current-password" />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="passwordForm.newPassword" type="password" show-password autocomplete="new-password" />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="passwordForm.confirmPassword" type="password" show-password autocomplete="new-password" @keyup.enter="submitPasswordChange" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="passwordSubmitting" @click="submitPasswordChange">确认修改</el-button>
      </template>
    </el-dialog>

    <div class="body" :class="{ collapsed: isSiderCollapsed }">
      <!-- 窄屏遮罩：点击关闭二级导航抽屉 -->
      <div v-if="mobileSiderOpen" class="siderBackdrop" @click="closeMobileSider()"></div>

      <!-- 二级侧栏：只承载当前一级分组下的页面入口 -->
      <aside
        id="secondary-navigation"
        ref="siderEl"
        class="sider"
        :class="{ collapsed: isSiderCollapsed, mobileOpen: mobileSiderOpen }"
        aria-label="二级导航"
      >
        <div v-if="activeSection" class="siderHeader">
          <div class="siderTitleLine">
            <h2 class="siderTitle">{{ activeSection.label }}</h2>
            <span class="siderCount">{{ sectionLinkCount(activeSection) }} 项</span>
          </div>
          <p class="siderDesc">{{ activeSection.description }}</p>
        </div>

        <nav class="sideNav" aria-label="当前分组的二级页面">
          <template v-for="item in activeSection?.items || []" :key="item.path || item.label">
            <!-- 带子项的模块展开为分组标题 + 可直达页面，避免在侧栏里再藏一层折叠菜单 -->
            <div v-if="item.children" class="navGroup">
              <div class="navGroupTitle">
                <el-icon v-if="item.icon" class="groupIcon"><component :is="item.icon" /></el-icon>
                <span class="menuLabel">{{ item.label }}</span>
              </div>
              <button
                v-for="child in item.children"
                :key="child.path"
                type="button"
                class="navItem navItem--nested"
                :class="{ active: activeMenuPath === child.path }"
                :aria-current="activeMenuPath === child.path ? 'page' : undefined"
                :aria-label="child.label"
                :title="child.label"
                @click="switchTab(child.path)"
              >
                <el-icon v-if="child.icon" class="menuIcon"><component :is="child.icon" /></el-icon>
                <span class="menuLabel">{{ child.label }}</span>
              </button>
            </div>

            <button
              v-else
              type="button"
              class="navItem navItem--direct"
              :class="{ active: activeMenuPath === item.path }"
              :aria-current="activeMenuPath === item.path ? 'page' : undefined"
              :aria-label="item.label"
              :title="item.label"
              @click="switchTab(item.path)"
            >
              <el-icon v-if="item.icon" class="menuIcon"><component :is="item.icon" /></el-icon>
              <span class="menuLabel">{{ item.label }}</span>
            </button>
          </template>
        </nav>

        <button
          class="siderToggle"
          type="button"
          :aria-expanded="!isSiderCollapsed"
          :aria-label="isSiderCollapsed ? '展开二级导航' : '收起二级导航'"
          :title="isSiderCollapsed ? '展开二级导航' : undefined"
          @click="toggleSider"
        >
          <el-icon :size="16"><component :is="isSiderCollapsed ? Expand : Fold" /></el-icon>
          <span v-if="!isSiderCollapsed">收起二级导航</span>
        </button>
      </aside>

      <!-- 主内容区 -->
      <main class="main">
        <!-- Tab 标签栏 -->
        <div class="tabBar">
          <!-- 窄屏下二级导航收进抽屉，保留完整页面入口 -->
          <button
            ref="mobileSiderBtnRef"
            class="mobileSiderBtn"
            type="button"
            :aria-expanded="mobileSiderOpen"
            aria-controls="secondary-navigation"
            @click="setMobileSiderOpen(!mobileSiderOpen)"
          >
            <el-icon :size="16"><Expand /></el-icon>
            <span>二级导航</span>
          </button>
          <div class="tabs">
            <div
              v-for="tab in tabs"
              :key="tab.path"
              class="tab"
              :class="{ active: activeTab === tab.path }"
              @click="switchTab(tab.path)"
            >
              <span class="tabLabel">{{ tab.label }}</span>
              <span v-if="tab.closable" class="tabClose" @click="closeTab(tab.path, $event)">×</span>
            </div>
          </div>
        </div>

        <div class="mainContainer">
          <RouterView v-slot="{ Component }">
            <component :is="Component" :user="user" :loading="loading" :errorMsg="errorMsg" />
          </RouterView>
        </div>
      </main>
    </div>

  </div>
</template>

<style scoped>
.layout {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
}

/* ========================================
   顶部栏
   ======================================== */
.topbar {
  height: var(--g-topbar-height, 64px);
  flex-shrink: 0;
  background: var(--g-bg);
  border-bottom: 1px solid var(--g-border-strong);
  display: flex;
  align-items: center;
  gap: 20px;
  padding: 0 20px;
  position: relative;
  z-index: 100;
  box-shadow: 0 1px 0 rgba(23, 23, 23, 0.02);
}

.topLeft {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}

/* 品牌与一级导航之间的短竖线，划清品牌区和导航区的边界 */
.topLeft::after {
  content: '';
  width: 1px;
  height: 28px;
  margin-left: 6px;
  background: var(--g-border-strong);
  flex-shrink: 0;
}

.brandMark {
  width: 36px;
  height: 36px;
  background: var(--g-text);
  color: #fff;
  border-radius: 9px;
  display: grid;
  place-items: center;
  font-weight: 800;
  font-size: 17px;
  letter-spacing: -0.03em;
}

.brandName {
  font-size: 18px;
  font-weight: 800;
  color: var(--g-text);
  letter-spacing: -0.02em;
  white-space: nowrap;
}

.topRight {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  margin-left: auto;
}

.iconBtn {
  border: 1px solid var(--g-border) !important;
  background: var(--g-bg) !important;
  color: var(--g-text-muted) !important;
  width: 36px !important;
  height: 36px !important;
}

.iconBtn:hover {
  background: var(--g-bg-muted) !important;
  color: var(--g-text) !important;
}

.iconBtn.voiceOn {
  background: var(--g-text) !important;
  color: #fff !important;
  border-color: var(--g-text) !important;
}

.noticeBadge :deep(.el-badge__content) {
  background: var(--g-danger) !important;
  font-size: 10px;
  font-weight: 700;
}

.userChip {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 4px 8px 4px 4px;
  border-radius: var(--g-radius);
}

.avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  display: grid;
  place-items: center;
  font-size: 13px;
  font-weight: 700;
}

.name {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--g-text);
}

.status {
  font-size: 12px;
  color: var(--g-text-muted);
}

.status.error {
  color: var(--g-danger);
}

.logoutBtn {
  font-size: 13.5px;
  color: var(--g-text-muted) !important;
  font-weight: 500;
}

.logoutBtn:hover {
  color: var(--g-text) !important;
}

/* 角色标签：三级用三种强度，ADMIN 最重，一眼分辨当前身份 */
.roleTag {
  font-size: 11px;
  font-weight: 600;
  line-height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid var(--g-border);
  background: var(--g-bg-muted);
  color: var(--g-text-muted);
  white-space: nowrap;
}

.roleTag.role-DEPT_ADMIN {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #1d4ed8;
}

.roleTag.role-ADMIN {
  border-color: var(--g-text);
  background: var(--g-text);
  color: #fff;
}

/* ========================================
   主体：二级侧栏 + 内容；一级导航位于顶部栏内
   ======================================== */
.body {
  flex: 1;
  display: grid;
  grid-template-columns: var(--g-sidebar-width, 232px) 1fr;
  min-height: 0;
  position: relative;
  transition: grid-template-columns 0.2s ease;
}

.body.collapsed {
  grid-template-columns: var(--g-sidebar-collapsed-width, 56px) 1fr;
}

.siderBackdrop {
  display: none;
}

/* ========================================
   二级侧边栏
   ======================================== */
.sider {
  background: var(--g-sidebar-bg, #FAFAFA);
  border-right: 1px solid var(--g-border);
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  position: relative;
}

.siderHeader {
  flex-shrink: 0;
  padding: 16px 16px 13px;
  border-bottom: 1px solid var(--g-border);
}

.siderTitleLine {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.siderTitle {
  margin: 0;
  font-size: 17px;
  font-weight: 700;
  line-height: 1.25;
  letter-spacing: -0.01em;
  color: var(--g-text);
}

/* 数量改为轻量文字，不再用带边框的胶囊，降低侧栏头部的视觉重量 */
.siderCount {
  flex-shrink: 0;
  color: var(--g-text-faint);
  font-size: 11.5px;
  font-weight: 500;
  line-height: 18px;
}

.siderDesc {
  margin: 5px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--g-text-muted);
}

.sideNav {
  flex: 1;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  padding: 8px 8px 16px;
}

.navGroup {
  margin-top: 6px;
}

.navGroup:first-child {
  margin-top: 0;
}

.navGroupTitle {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 8px 10px 6px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: 0.08em;
  color: var(--g-text-faint);
  user-select: none;
}

.groupIcon {
  flex-shrink: 0;
  font-size: 14px;
}

.navItem {
  position: relative;
  width: 100%;
  min-height: 38px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: var(--g-radius);
  background: transparent;
  display: flex;
  align-items: center;
  gap: 9px;
  cursor: pointer;
  color: var(--g-text-muted);
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.3;
  text-align: left;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.navItem + .navItem {
  margin-top: 2px;
}

.navGroup + .navItem,
.navItem + .navGroup {
  margin-top: 8px;
}

.navItem:hover {
  background: var(--g-bg-muted);
  color: var(--g-text);
}

/* 当前项：浅灰底 + 加粗 + 左侧 3px 指示条，去掉描边和阴影 */
.navItem.active {
  background: var(--g-bg-muted);
  color: var(--g-text);
  font-weight: 600;
}

.navItem.active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 3px;
  height: 16px;
  border-radius: 2px;
  background: var(--g-text);
  transform: translateY(-50%);
}

.navItem:focus-visible {
  outline: 2px solid var(--g-text);
  outline-offset: -2px;
}

.menuIcon {
  flex-shrink: 0;
  font-size: 16px;
  color: var(--g-text-faint);
  transition: color 0.14s ease;
}

.navItem:hover .menuIcon,
.navItem.active .menuIcon {
  color: var(--g-text);
}

.menuLabel {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.siderToggle {
  flex-shrink: 0;
  height: 44px;
  margin: 0;
  padding: 0 16px;
  border: none;
  border-top: 1px solid var(--g-border);
  border-radius: 0;
  background: transparent;
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  color: var(--g-text-muted);
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  text-align: left;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.siderToggle:hover {
  background: var(--g-bg-muted);
  color: var(--g-text);
}

.siderToggle:focus-visible {
  outline: 2px solid var(--g-text);
  outline-offset: -2px;
}

/* 折叠态仅保留图标，窄屏抽屉会在下面恢复完整样式 */
.sider.collapsed .siderHeader {
  display: none;
}

.sider.collapsed .sideNav {
  padding: 10px 6px;
}

.sider.collapsed .navGroup {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--g-border);
}

.sider.collapsed .navGroup:first-child {
  margin-top: 0;
  padding-top: 0;
  border-top: 0;
}

.sider.collapsed .navGroupTitle {
  display: none;
}

.sider.collapsed .navItem {
  justify-content: center;
  padding: 0;
}

.sider.collapsed .navItem + .navItem {
  margin-top: 4px;
}

.sider.collapsed .menuLabel {
  display: none;
}

.sider.collapsed .siderToggle {
  justify-content: center;
  padding: 0;
}

/* ========================================
   顶部栏内的一级导航
   ======================================== */
.primaryNav {
  display: flex;
  align-items: stretch;
  align-self: stretch;
  flex: 0 1 auto;
  min-width: 0;
}

/* 一级导航去掉紧凑分段壳，改用全高页签：留白更足，选中态以墨色底线收口 */
.primaryNavInner {
  display: flex;
  align-items: stretch;
  align-self: stretch;
  gap: 4px;
  min-width: 0;
}

.primaryTab {
  position: relative;
  height: 100%;
  min-width: 112px;
  padding: 0 22px;
  border: 0;
  border-radius: 0;
  background: transparent;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 9px;
  cursor: pointer;
  color: var(--g-text-secondary);
  font: inherit;
  font-size: 15.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  white-space: nowrap;
  transition: background-color 0.16s ease, color 0.16s ease;
}

.primaryTab:hover {
  background: linear-gradient(180deg, rgba(250, 250, 250, 0) 28%, rgba(23, 23, 23, 0.035) 100%);
  color: var(--g-text);
}

/* 选中项：轻微底部晕染 + 3px 墨色底线，分量足但不做成突兀的实心按钮 */
.primaryTab.active {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0) 28%, rgba(23, 23, 23, 0.06) 100%);
  color: var(--g-text);
}

.primaryTab.active::after {
  content: '';
  position: absolute;
  left: 16px;
  right: 16px;
  bottom: -1px;
  height: 3px;
  border-radius: 3px 3px 0 0;
  background: var(--g-text);
}

.primaryTab.active:hover {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0) 28%, rgba(23, 23, 23, 0.06) 100%);
  color: var(--g-text);
}

.primaryTab:focus-visible {
  outline: 2px solid var(--g-text);
  outline-offset: -6px;
  border-radius: 6px;
}

.primaryIcon {
  font-size: 18px;
}

.primaryLabel {
  line-height: 1;
  white-space: nowrap;
}

/* ========================================
   主内容区
   ======================================== */
.main {
  overflow: hidden;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--g-bg);
}

/* Tab 栏 */
.tabBar {
  height: 40px;
  flex-shrink: 0;
  background: var(--g-bg-subtle);
  border-bottom: 1px solid var(--g-border);
  display: flex;
  align-items: center;
  padding: 0 12px;
}

.mobileSiderBtn {
  display: none;
  flex-shrink: 0;
  align-items: center;
  gap: 6px;
  height: 30px;
  margin-right: 8px;
  padding: 0 10px;
  border: 1px solid var(--g-border-strong);
  border-radius: var(--g-radius);
  background: var(--g-bg);
  color: var(--g-text-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  white-space: nowrap;
}

.mobileSiderBtn:hover {
  background: var(--g-bg-muted);
  color: var(--g-text);
}

.mobileSiderBtn:focus-visible {
  outline: 2px solid var(--g-text);
  outline-offset: 2px;
}

.tabs {
  display: flex;
  align-items: stretch;
  gap: 2px;
  height: 100%;
  overflow-x: auto;
  flex: 1;
}

.tabs::-webkit-scrollbar {
  display: none;
}

.tab {
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  height: 100%;
  padding: 0 12px;
  cursor: pointer;
  font-size: 13px;
  color: var(--g-text-muted);
  white-space: nowrap;
  transition: color 0.12s ease;
  font-weight: 500;
}

.tab:hover {
  color: var(--g-text);
}

.tab.active {
  color: var(--g-text);
  font-weight: 600;
}

/* 当前页只留文字加粗 + 底部 2px 黑线，不再用白底卡片，和一级、二级导航区分开 */
.tab.active::after {
  content: '';
  position: absolute;
  left: 12px;
  right: 12px;
  bottom: 0;
  height: 2px;
  background: var(--g-text);
}

.tabClose {
  font-size: 14px;
  line-height: 1;
  padding: 0 2px;
  border-radius: 3px;
  color: var(--g-text-faint);
  transition: all 0.12s;
}

.tabClose:hover {
  background: var(--g-border);
  color: var(--g-text);
}

.mainContainer {
  flex: 1;
  overflow: auto;
  padding: 20px;
  width: 100%;
  max-width: 100%;
}

/* ========================================
   转移弹层
   ======================================== */
.transferPanel {
  padding: 4px 0;
}

.panelTitle {
  font-size: 14px;
  font-weight: 700;
  color: var(--g-text);
  margin-bottom: 12px;
}

.transferPanel .empty {
  padding: 20px 0;
  text-align: center;
  color: var(--g-text-faint);
  font-size: 13px;
}

.transferPanel .list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.transferPanel .item {
  padding: 10px 12px;
  background: var(--g-bg-subtle);
  border-radius: var(--g-radius);
  border: 1px solid var(--g-border);
}

.transferPanel .metaLine {
  display: flex;
  justify-content: space-between;
  margin-bottom: 4px;
}

.transferPanel .id {
  font-family: var(--g-font-mono);
  font-size: 12px;
  font-weight: 600;
  color: var(--g-text);
}

.transferPanel .time {
  font-size: 11px;
  color: var(--g-text-faint);
}

.transferPanel .desc {
  font-size: 13px;
  color: var(--g-text-secondary);
  margin-bottom: 8px;
}

.transferPanel .actions {
  display: flex;
  gap: 8px;
}

/* ========================================
   响应式
   ======================================== */
@media (max-width: 900px) {
  .body,
  .body.collapsed {
    grid-template-columns: 1fr;
    overflow: hidden;
  }

  /* 窄屏不丢弃二级导航，而是改成从左侧滑出的抽屉；放在主体内，天然避开顶部栏 */
  .sider {
    position: absolute;
    top: 0;
    bottom: 0;
    padding-bottom: env(safe-area-inset-bottom);
    left: 0;
    z-index: 45;
    width: min(82vw, 260px);
    transform: translateX(-100%);
    /* 收起的抽屉不可见也不进入键盘焦点顺序，收起动画结束后再隐藏 */
    visibility: hidden;
    pointer-events: none;
    transition: transform 0.2s ease, box-shadow 0.2s ease, visibility 0s linear 0.2s;
  }

  .sider.mobileOpen {
    transform: translateX(0);
    visibility: visible;
    pointer-events: auto;
    box-shadow: var(--g-shadow-md);
    transition: transform 0.2s ease, box-shadow 0.2s ease, visibility 0s linear 0s;
  }

  .sider.collapsed .siderHeader {
    display: block;
  }

  .sider.collapsed .sideNav {
    padding: 8px 8px 16px;
  }

  .sider.collapsed .navGroup {
    margin-top: 6px;
    padding-top: 0;
    border-top: 0;
  }

  .sider.collapsed .navGroupTitle {
    display: flex;
  }

  .sider.collapsed .navItem {
    justify-content: flex-start;
    padding: 0 10px;
  }

  .sider.collapsed .menuLabel {
    display: inline;
  }

  .siderToggle {
    display: none;
  }

  .siderBackdrop {
    display: block;
    position: absolute;
    inset: 0;
    z-index: 40;
    background: rgba(23, 23, 23, 0.28);
  }

  .mobileSiderBtn {
    display: inline-flex;
  }

  /* 平板宽度收紧一级入口与右侧图标，给品牌和操作区留出空间 */
  .topbar {
    gap: 10px;
    padding: 0 14px;
  }

  .primaryTab {
    min-width: 0;
    padding: 0 12px;
    gap: 6px;
    font-size: 14px;
  }

  .iconBtn {
    width: 34px !important;
    height: 34px !important;
  }
}

@media (max-width: 840px) {
  /* 中等宽度先收起角色标签，保留姓名与头像，避免顶栏挤在一起 */
  .userChip .roleTag {
    display: none;
  }
}

@media (max-width: 760px) {
  .brandName {
    display: none;
  }
}

@media (max-width: 700px) {
  /* 中等宽度收紧顶部栏和一级按钮间距，避免导航被挤压或出现内容溢出 */
  .topbar {
    gap: 8px;
  }

  .primaryNavInner {
    gap: 2px;
  }

  .primaryTab {
    padding: 0 10px;
  }
}

@media (max-width: 640px) {
  /* 窄屏顶部栏折成两行：第一行品牌与操作，第二行一级导航 */
  .topbar {
    height: auto;
    flex-wrap: wrap;
    column-gap: 8px;
    row-gap: 0;
    padding: 0 10px;
  }

  .topLeft,
  .topRight {
    height: 52px;
  }

  .topRight {
    gap: 4px;
  }

  /* 窄屏只保留头像，收起用户名和角色文字，避免顶部栏把页面撑出横向滚动 */
  .userChip {
    padding: 0;
    gap: 0;
  }

  .userChip .name,
  .userChip .roleTag {
    display: none;
  }

  .logoutBtn {
    padding: 0 6px;
  }

  /* 一级导航已独占一行，品牌区不再需要竖线分隔 */
  .topLeft::after {
    display: none;
  }

  /* 一级导航独占第二行：恢复为轻量分段样式，保持 44px 触控高度 */
  .primaryNav {
    order: 3;
    flex: 0 0 calc(100% + 20px);
    height: auto;
    margin: 0 -10px;
    padding: 6px 10px 7px;
    border-top: 1px solid var(--g-border);
    background: var(--g-bg-subtle);
  }

  .primaryNavInner {
    width: 100%;
    align-items: center;
    gap: 4px;
  }

  .primaryTab {
    flex: 1;
    min-width: 0;
    height: 44px;
    padding: 0 8px;
    gap: 6px;
    border-radius: var(--g-radius);
    font-size: 14px;
    letter-spacing: 0.02em;
  }

  .primaryTab:hover {
    background: rgba(23, 23, 23, 0.04);
  }

  .primaryTab.active,
  .primaryTab.active:hover {
    background: var(--g-bg);
    box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06), inset 0 0 0 1px var(--g-border-strong);
  }

  .primaryTab.active::after {
    display: none;
  }

  .primaryIcon {
    font-size: 17px;
  }
}
</style>


