import { createRouter, createWebHistory } from 'vue-router'
import { can, ensurePermissions, ensureProfile } from '../utils/auth'
import { tryRefresh } from '../api/http'

import LoginView from '../views/LoginView.vue'
import HomeView from '../views/HomeView.vue'
import DashboardView from '../views/DashboardView.vue'
import DeptView from '../views/DeptView.vue'
import UsersView from '../views/UsersView.vue'
import UserRolesView from '../views/UserRolesView.vue'
import WorkRecordsView from '../views/WorkRecordsView.vue'
import WorkloadCategoryReportView from '../views/WorkloadCategoryReportView.vue'
import WorkCategoryView from '../views/WorkCategoryView.vue'
import PermissionView from '../views/PermissionView.vue'
import SystemConfigView from '../views/SystemConfigView.vue'

import SupplierListView from '../views/SupplierListView.vue'
import SupplierEditView from '../views/SupplierEditView.vue'
import ContractListView from '../views/ContractListView.vue'
import ContractEditView from '../views/ContractEditView.vue'
import ContractDetailView from '../views/ContractDetailView.vue'
import ContractPaymentView from '../views/ContractPaymentView.vue'

// 手机端页面单独分包：报修人不该为了填一张表单下载管理端的组件库
const MobileTicketFormView = () => import('../views/m/MobileTicketFormView.vue')
const MobileTicketQueryView = () => import('../views/m/MobileTicketQueryView.vue')
const MobileTicketDetailView = () => import('../views/m/MobileTicketDetailView.vue')
// 运维手机处理页：钉钉推送链接的落地页。要登录（守卫自动带 redirect 回跳），不是 meta.public
const MobileTicketHandleView = () => import('../views/m/MobileTicketHandleView.vue')
// 管理端工单页同样按需加载：渠道维护页内联了二维码编码器，不该让首屏主包为它买单
const TicketInboxView = () => import('../views/TicketInboxView.vue')
const TaskBoardView = () => import('../views/TaskBoardView.vue')
const TicketDetailView = () => import('../views/TicketDetailView.vue')
const TicketChannelView = () => import('../views/TicketChannelView.vue')
const TicketSatisfactionReportView = () => import('../views/TicketSatisfactionReportView.vue')
// 凭据保管库：敏感数据单独拆页，首屏不必多背一个加解密组件
const CredentialListView = () => import('../views/CredentialListView.vue')
const SqlSnippetView = () => import('../views/SqlSnippetView.vue')
// 数据库文档：按需加载，ER 图依赖 ECharts
const DbDocParseView = () => import('../views/DbDocParseView.vue')
const DbDocCatalogView = () => import('../views/DbDocCatalogView.vue')
const DbDocSystemView = () => import('../views/DbDocSystemView.vue')
const DbDocListView = () => import('../views/DbDocListView.vue')
const DbDocDetailView = () => import('../views/DbDocDetailView.vue')
// 审计日志：仅管理员使用，按需加载不进首屏主包
const AuditLogView = () => import('../views/AuditLogView.vue')
// 日常巡检：按需加载，打印/导出依赖 SheetJS，不进首屏主包
const InspectionTodayView = () => import('../views/InspectionTodayView.vue')
const InspectionRecordsView = () => import('../views/InspectionRecordsView.vue')
const InspectionTemplatesView = () => import('../views/InspectionTemplatesView.vue')

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/login', meta: { public: true } },
    { path: '/login', name: 'login', component: LoginView, meta: { public: true } },
    {
      path: '/',
      component: HomeView,
      children: [
        { path: 'home', name: 'home', component: DashboardView },
        { path: 'work-records', name: 'work-records', component: WorkRecordsView },
        // --- 手机端登记上来的问题：受理台 + 处理详情 ---
        { path: 'tickets', name: 'tickets', component: TicketInboxView },
        { path: 'board', name: 'board', component: TaskBoardView },
        // 详情页不在侧边菜单里，标签名靠 meta.label 提供，否则顶部 Tab 会显示成一串路径
        { path: 'tickets/:id', name: 'ticket-detail', component: TicketDetailView, meta: { label: '工单处理' } },
        // --- 日常巡检：填写/记录全员开放，模板维护收给科室管理员（服务端 inspection.manage 同步收口） ---
        { path: 'inspection/today', name: 'inspection-today', component: InspectionTodayView },
        // 记录/模板页不在侧边菜单里，标签名靠 meta.label 提供，否则顶部 Tab 会显示成一串路径
        { path: 'inspection/records', name: 'inspection-records', component: InspectionRecordsView, meta: { label: '巡检记录' } },
        { path: 'inspection/templates', name: 'inspection-templates', component: InspectionTemplatesView, meta: { label: '巡检模板维护', roles: ['DEPT_ADMIN'], permission: 'inspection.manage' } },
        { path: 'reports/ticket-satisfaction', name: 'report-ticket-satisfaction', component: TicketSatisfactionReportView },

        // --- supplier ---
        { path: 'supplier/list', name: 'supplier-list', component: SupplierListView },
        // 台账维护收给科室管理员（服务端 supplier.manage 同步收口）；列表仍对登录用户开放
        { path: 'supplier/edit', name: 'supplier-create', component: SupplierEditView, meta: { roles: ['DEPT_ADMIN'], permission: 'supplier.manage' } },
        { path: 'supplier/edit/:id', name: 'supplier-edit', component: SupplierEditView, meta: { roles: ['DEPT_ADMIN'], permission: 'supplier.manage' } },

        // --- db-doc ---
        // 系统资产维护与 SQL 导入是“写”入口，收给科室管理员（服务端 dbDoc.manage 同步收口）
        { path: 'db-doc/systems', name: 'db-doc-systems', component: DbDocSystemView, meta: { roles: ['DEPT_ADMIN'], permission: 'dbDoc.manage' } },
        { path: 'db-doc/catalog', name: 'db-doc-catalog', component: DbDocCatalogView },
        { path: 'db-doc/parse', name: 'db-doc-parse', component: DbDocParseView, meta: { roles: ['DEPT_ADMIN'], permission: 'dbDoc.manage' } },
        { path: 'db-doc/list', name: 'db-doc-list', component: DbDocListView },
        { path: 'db-doc/detail/:id', name: 'db-doc-detail', component: DbDocDetailView, meta: { label: '文档详情' } },
        { path: 'sql-snippets', name: 'sql-snippets', component: SqlSnippetView },

        // --- contract ---
        { path: 'contract/list', name: 'contract-list', component: ContractListView },
        { path: 'contract/edit', name: 'contract-create', component: ContractEditView },
        { path: 'contract/edit/:id', name: 'contract-edit', component: ContractEditView },
        { path: 'contract/detail/:id', name: 'contract-detail', component: ContractDetailView },
        { path: 'contract/payment/:contractId', name: 'contract-payment', component: ContractPaymentView },

        // --- credential vault ---
        { path: 'credential', name: 'credential', component: CredentialListView, meta: { roles: ['ADMIN'], permission: 'credential.manage' } },

        // --- 系统管理：直接敲 URL 也要拦，菜单隐藏只是不给人误点 ---
        // roles = 代码内置下限（配置读不到时兜底）；permission = 可在「权限设置」里调高的权限点
        { path: 'depts', name: 'depts', component: DeptView, meta: { roles: ['ADMIN'], permission: 'dept.manage' } },
        { path: 'users', name: 'users', component: UsersView, meta: { roles: ['ADMIN'], permission: 'user.manage' } },
        // 人员角色设置：只管「人 ↔ 角色」的对应关系，功能门槛本身在 /permissions 调
        { path: 'user-roles', name: 'user-roles', component: UserRolesView, meta: { roles: ['ADMIN'], permission: 'user.manage' } },
        { path: 'work-categories', name: 'work-categories', component: WorkCategoryView, meta: { roles: ['DEPT_ADMIN'], permission: 'workCategory.manage' } },
        { path: 'ticket-channels', name: 'ticket-channels', component: TicketChannelView, meta: { roles: ['DEPT_ADMIN'], permission: 'ticketChannel.manage' } },
        { path: 'sys-configs', name: 'sys-configs', component: SystemConfigView, meta: { roles: ['ADMIN'], permission: 'sysConfig.manage' } },
        { path: 'permissions', name: 'permissions', component: PermissionView, meta: { roles: ['ADMIN'], permission: 'permission.manage' } },
        // 审计日志固定 ADMIN，不挂权限点：查日志的门槛不允许被配置调低
        { path: 'audit-logs', name: 'audit-logs', component: AuditLogView, meta: { roles: ['ADMIN'] } },
        {
          path: 'reports',
          children: [
            { path: 'workload-category', name: 'report-workload-category', component: WorkloadCategoryReportView }
          ]
        }
      ]
    },
    // --- 手机端问题登记（报修人免登录，必须 meta.public，否则守卫会把人踢到管理端登录页） ---
    // /m/query 要排在 /m/:channelCode 之前：静态段优先，但顺序写清楚比依赖路由排序更可靠
    { path: '/m/query', name: 'm-query', component: MobileTicketQueryView, meta: { public: true } },
    { path: '/m/ticket/:ticketNo', name: 'm-ticket', component: MobileTicketDetailView, meta: { public: true } },
    // 运维手机处理页：需登录 + ticket.manage（服务端同科室校验兜底），未登录先跳登录再原路回来
    { path: '/m/handle/:id', name: 'm-handle', component: MobileTicketHandleView, meta: { permission: 'ticket.manage', roles: ['USER'] } },
    { path: '/m', redirect: '/m/query' },
    { path: '/m/:channelCode', name: 'm-form', component: MobileTicketFormView, meta: { public: true } },
    { path: '/:pathMatch(.*)*', redirect: '/' }
  ]
})

router.beforeEach(async (to) => {
  if (to.meta?.public) return true
  let token = sessionStorage.getItem('access_token')
  if (!token) {
    // 保持登录：钉钉推送链接隔天点开时 sessionStorage 早已清空，
    // 先凭长效 Cookie 静默换新 token，成功就直接进目标页，不打扰用户
    const ok = await tryRefresh()
    if (!ok) return { path: '/login', query: { redirect: to.fullPath } }
    token = sessionStorage.getItem('access_token')
    if (!token) return { path: '/login', query: { redirect: to.fullPath } }
  }

  const roles = to.meta?.roles
  const permission = to.meta?.permission
  if ((!roles || roles.length === 0) && !permission) return true

  // 只有需要收口的路由才付这次 /auth/me 的代价；缓存命中时不会重复请求
  const profile = await ensureProfile()
  if (!profile) {
    // 拉不到档案就绝不放行：此时 http 层多半已在跳登录，取消本次导航即可
    return false
  }
  // 权限点配置拉取失败不阻断导航：can() 会退回 meta.roles 这个内置下限
  await ensurePermissions()
  if (!can(permission, roles)) {
    // 回首页并在 query 里留痕，由 HomeView 弹一次「权限不足」提示
    return { path: '/home', query: { denied: to.fullPath } }
  }
  return true
})

export default router

