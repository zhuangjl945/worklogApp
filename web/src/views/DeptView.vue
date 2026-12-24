<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowRight,
  CircleClose,
  Delete,
  EditPen,
  Folder,
  InfoFilled,
  MoreFilled,
  OfficeBuilding,
  Plus,
  RefreshRight,
  Search,
  SwitchButton
} from '@element-plus/icons-vue'
import { deptCreate, deptDelete, deptTree, deptUpdate, deptUpdateStatus } from '../api/dept'

const loading = ref(false)
const loadError = ref('')
const treeData = ref([])
const filterText = ref('')
// 目录范围：all=全部，root=一级科室，branch=有下级科室
const scopeFilter = ref('all')
const treeRef = ref()
const currentNode = ref(null)

const dialogVisible = ref(false)
const dialogMode = ref('create')
const currentId = ref(null)
const saving = ref(false)
const statusSaving = ref(false)
const deleting = ref(false)

const formRef = ref()
const form = reactive({
  deptCode: '',
  deptName: '',
  parentId: null,
  sortOrder: 0,
  status: 1
})

const rules = {
  deptName: [
    { required: true, whitespace: true, message: '请输入科室名称', trigger: 'blur' },
    { max: 100, message: '科室名称不能超过 100 个字符', trigger: 'blur' }
  ],
  deptCode: [
    { required: true, whitespace: true, message: '请输入科室编码', trigger: 'blur' },
    { max: 20, message: '科室编码不能超过 20 个字符', trigger: 'blur' }
  ]
}

const treeProps = { label: 'deptName', children: 'children' }
const parentTreeProps = { label: 'pickerLabel', children: 'children' }

function compareDept(a, b) {
  const sortDiff = Number(a.sortOrder ?? 0) - Number(b.sortOrder ?? 0)
  if (sortDiff !== 0) return sortDiff
  return Number(a.id ?? 0) - Number(b.id ?? 0)
}

function normalizeNode(raw) {
  const deptName = String(raw?.deptName ?? '').trim() || '未命名科室'
  const deptCode = String(raw?.deptCode ?? '').trim()
  const rawSort = Number(raw?.sortOrder)
  return {
    ...raw,
    id: raw?.id == null ? null : Number(raw.id),
    parentId: raw?.parentId == null ? null : Number(raw.parentId),
    deptName,
    deptCode,
    sortOrder: Number.isFinite(rawSort) ? rawSort : 0,
    status: Number(raw?.status) === 0 ? 0 : 1,
    pickerLabel: deptCode ? `${deptName}（${deptCode}）` : deptName,
    children: (Array.isArray(raw?.children) ? raw.children : [])
      .map(normalizeNode)
      .filter((node) => node.id != null && Number.isFinite(node.id))
      .sort(compareDept)
  }
}

function normalizeTree(list) {
  return (Array.isArray(list) ? list : [])
    .map(normalizeNode)
    .filter((node) => node.id != null && Number.isFinite(node.id))
    .sort(compareDept)
}

function walkTree(nodes, visitor, depth = 0, parent = null, path = []) {
  for (const node of nodes || []) {
    visitor(node, depth, parent, path)
    if (node.children?.length) {
      walkTree(node.children, visitor, depth + 1, node, [...path, node])
    }
  }
}

function findNodePath(nodes, id, ancestors = []) {
  for (const node of nodes || []) {
    const nextPath = [...ancestors, node]
    if (node.id === id) return nextPath
    const childPath = findNodePath(node.children, id, nextPath)
    if (childPath) return childPath
  }
  return null
}

const nodeIndex = computed(() => {
  const map = new Map()
  walkTree(treeData.value, (node) => map.set(node.id, node))
  return map
})

const allDepts = computed(() => {
  const list = []
  walkTree(treeData.value, (node) => list.push(node))
  return list
})

const rootIds = computed(() => new Set(treeData.value.map((node) => node.id)))

const stats = computed(() => {
  let root = 0
  let branch = 0
  for (const node of allDepts.value) {
    if (rootIds.value.has(node.id)) root += 1
    if (node.children?.length) branch += 1
  }
  return {
    total: allDepts.value.length,
    root,
    branch
  }
})

const scopeOptions = computed(() => [
  { value: 'all', label: '全部', count: stats.value.total },
  { value: 'root', label: '一级', count: stats.value.root },
  { value: 'branch', label: '有下级', count: stats.value.branch }
])

const hasActiveFilter = computed(() => Boolean(filterText.value.trim()) || scopeFilter.value !== 'all')

const visibleCount = computed(
  () => allDepts.value.filter((node) => matchesKeyword(node, filterText.value) && matchesScope(node)).length
)

const emptyTreeText = computed(() => {
  if (loadError.value) return '科室目录加载失败'
  if (!treeData.value.length) return '还没有科室'
  if (hasActiveFilter.value) return '没有符合条件的科室'
  return '暂无科室'
})

function normalizeParentId(value) {
  // 树选择器清空时可能给出空字符串，必须统一转为 null，避免被 Number('') 误算为 0
  if (value === '' || value == null) return null
  const parentId = Number(value)
  return Number.isFinite(parentId) ? parentId : null
}

function matchesKeyword(node, value) {
  const keyword = String(value ?? '').trim().toLowerCase()
  if (!keyword) return true
  return (
    String(node?.deptName ?? '').toLowerCase().includes(keyword) ||
    String(node?.deptCode ?? '').toLowerCase().includes(keyword)
  )
}

function matchesScope(node) {
  if (scopeFilter.value === 'root') return rootIds.value.has(node.id)
  if (scopeFilter.value === 'branch') return Boolean(node.children?.length)
  return true
}

function nodeIsVisible(node) {
  return Boolean(node) && matchesKeyword(node, filterText.value) && matchesScope(node)
}

function filterNode(value, data) {
  return matchesKeyword(data, value) && matchesScope(data)
}

function clearFilters() {
  filterText.value = ''
  scopeFilter.value = 'all'
}

const currentPath = computed(() => {
  if (!currentNode.value) return []
  return findNodePath(treeData.value, currentNode.value.id) || [currentNode.value]
})

const parentNode = computed(() => {
  if (currentPath.value.length <= 1) return null
  return currentPath.value[currentPath.value.length - 2]
})

const directChildren = computed(() => currentNode.value?.children || [])

const currentDepthLabel = computed(() => {
  if (!currentNode.value) return ''
  return currentPath.value.length <= 1 ? '一级科室' : `第 ${currentPath.value.length} 级科室`
})

function selectNodeById(id, { reveal = false } = {}) {
  const node = id == null ? null : nodeIndex.value.get(Number(id)) || null
  currentNode.value = node

  nextTick(() => {
    treeRef.value?.setCurrentKey?.(node?.id ?? null)
    syncTreeTabStop()
    if (!reveal || !node) return

    // 展开目标节点的祖先链，避免从详情跳转时选中项被折叠在树里
    const chain = []
    let treeNode = treeRef.value?.getNode?.(node.id)
    while (treeNode && treeNode !== treeRef.value?.store?.root) {
      if (!treeNode.isLeaf) chain.push(treeNode)
      treeNode = treeNode.parent
    }
    chain.reverse().forEach((item) => item.expand?.())

    nextTick(() => {
      const target = treeRef.value?.$el?.querySelector(`.el-tree-node[data-key="${node.id}"]`)
      target?.scrollIntoView({ block: 'nearest' })
    })
  })
}

// Element Plus 的树只在挂载时分配 Tab 入口，异步加载数据后需要手动补一个可聚焦节点，
// 否则键盘用户按 Tab 会直接跳过整个科室目录
function syncTreeTabStop() {
  const root = treeRef.value?.$el
  if (!root) return
  const items = Array.from(root.querySelectorAll('.el-tree-node.is-focusable[role="treeitem"]'))
  if (!items.length) return
  const visibleItems = items.filter((item) => item.offsetParent !== null)
  const currentEl =
    currentNode.value == null ? null : root.querySelector(`.el-tree-node[data-key="${currentNode.value.id}"]`)
  const target = (currentEl && visibleItems.includes(currentEl) ? currentEl : visibleItems[0]) || null
  items.forEach((item) => item.setAttribute('tabindex', item === target ? '0' : '-1'))
}

// 目录支持方向键上下切换（同步右侧详情），回车或空格选中当前项
function handleTreeKeydown(event) {
  if (event.altKey || event.ctrlKey || event.metaKey) return
  const item = event.target?.closest?.('.el-tree-node[role="treeitem"]')
  if (!item) return
  const key = event.key
  if (key === 'Enter' || key === ' ') {
    event.preventDefault()
    selectNodeById(Number(item.dataset.key), { reveal: true })
    return
  }
  if (key !== 'ArrowDown' && key !== 'ArrowUp') return
  // 方向键的焦点移动由 Element Plus 处理，这里按同一顺序同步选中项，浏览时无需再按回车
  const root = treeRef.value?.$el
  if (!root) return
  const items = Array.from(root.querySelectorAll('.el-tree-node.is-focusable[role="treeitem"]')).filter(
    (node) => node.offsetParent !== null
  )
  const index = items.indexOf(item)
  if (index < 0) return
  const nextItem = items[(index + (key === 'ArrowDown' ? 1 : -1) + items.length) % items.length]
  if (nextItem) selectNodeById(Number(nextItem.dataset.key), { reveal: true })
}

// Element Plus 的筛选遍历是异步的，等待它和视图都稳定后再同步 Tab 入口与选中项
async function waitTreeFilterSettled() {
  await new Promise((resolve) => setTimeout(resolve, 0))
  await nextTick()
}

let filterRunId = 0

async function navigateToNode(id) {
  if (id == null) return
  const target = nodeIndex.value.get(Number(id))
  if (!target) return

  // 目标节点若被当前搜索/范围筛选隐藏，先清除筛选并等树筛选完成，保证目录高亮与定位同步
  if (!nodeIsVisible(target)) {
    clearFilters()
    await nextTick()
    await waitTreeFilterSettled()
  }
  selectNodeById(target.id, { reveal: true })
}

async function applyTreeFilter() {
  const runId = ++filterRunId
  await nextTick()
  treeRef.value?.filter?.(filterText.value)
  await waitTreeFilterSettled()
  // 输入过程中可能连续触发筛选，过期的这一轮不再改动选中项
  if (runId !== filterRunId) return

  if (currentNode.value && !nodeIsVisible(currentNode.value)) {
    const first = allDepts.value.find(nodeIsVisible) || null
    selectNodeById(first?.id ?? null)
  } else if (!currentNode.value) {
    const first = allDepts.value.find(nodeIsVisible) || null
    if (first) selectNodeById(first.id)
  }

  // 被筛选隐藏的节点不能作为 Tab 入口，需要重新指向可见节点
  syncTreeTabStop()
  await nextTick()
  syncTreeTabStop()
}

watch([filterText, scopeFilter], () => {
  applyTreeFilter()
})

function errorText(error, fallback) {
  const raw = error?.message
  if (raw && raw !== 'Network Error') return raw
  return fallback
}

function isDismiss(error) {
  return error === 'cancel' || error === 'close'
}

async function load(options = {}) {
  if (loading.value) return

  const hasPreferred = Object.prototype.hasOwnProperty.call(options, 'preferredId')
  const preferredId = hasPreferred ? options.preferredId : currentNode.value?.id ?? null
  const fallbackToFirst = options.fallbackToFirst !== false
  const reveal = Boolean(options.reveal)

  loading.value = true
  loadError.value = ''

  try {
    const resp = await deptTree()
    treeData.value = normalizeTree(resp?.data)
    await nextTick()
    treeRef.value?.filter?.(filterText.value)
    await waitTreeFilterSettled()

    let nextNode = null
    if (preferredId != null) {
      const candidate = nodeIndex.value.get(Number(preferredId))
      if (nodeIsVisible(candidate)) nextNode = candidate
    }
    if (!nextNode && fallbackToFirst) {
      nextNode = allDepts.value.find(nodeIsVisible) || null
    }

    selectNodeById(nextNode?.id ?? null, {
      reveal: reveal && nextNode != null && Number(preferredId) === nextNode.id
    })
  } catch (error) {
    loadError.value = errorText(error, '加载科室目录失败，请稍后重试')
    ElMessage.error('加载科室目录失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

function handleNodeClick(data) {
  selectNodeById(data?.id)
}

function getNextSortOrder(parentValue) {
  const parentId = normalizeParentId(parentValue)
  const siblings = parentId == null ? treeData.value : nodeIndex.value.get(parentId)?.children || []
  const maxSort = siblings.reduce((max, node) => Math.max(max, Number(node.sortOrder) || 0), -1)
  return maxSort + 1
}

function openCreate(parent = null) {
  const parentId = normalizeParentId(parent?.id)
  dialogMode.value = 'create'
  currentId.value = null
  Object.assign(form, {
    deptCode: '',
    deptName: '',
    parentId,
    sortOrder: getNextSortOrder(parentId),
    status: 1
  })
  dialogVisible.value = true
  nextTick(() => formRef.value?.clearValidate?.())
}

function openEdit(node) {
  if (!node) return
  dialogMode.value = 'edit'
  currentId.value = node.id
  Object.assign(form, {
    deptCode: node.deptCode || '',
    deptName: node.deptName || '',
    parentId: normalizeParentId(node.parentId),
    sortOrder: Number(node.sortOrder) || 0,
    status: node.status === 0 ? 0 : 1
  })
  dialogVisible.value = true
  nextTick(() => formRef.value?.clearValidate?.())
}

const editingNode = computed(
  () => (currentId.value == null ? null : nodeIndex.value.get(Number(currentId.value)) || null)
)

// 编辑时排除当前节点及全部后代，避免把上级科室改到自己的下级节点形成环
function pruneParentOptions(nodes, excludedIds) {
  const result = []
  for (const node of nodes || []) {
    if (excludedIds.has(node.id)) continue
    result.push({
      ...node,
      children: pruneParentOptions(node.children, excludedIds)
    })
  }
  return result
}

const excludedParentIds = computed(() => {
  const excluded = new Set()
  if (dialogMode.value !== 'edit' || currentId.value == null) return excluded
  const editNode = nodeIndex.value.get(Number(currentId.value))
  if (!editNode) return excluded
  walkTree([editNode], (node) => excluded.add(node.id))
  return excluded
})

const parentTreeOptions = computed(() => {
  if (!excludedParentIds.value.size) return treeData.value
  return pruneParentOptions(treeData.value, excludedParentIds.value)
})

const selectedParentId = computed(() => normalizeParentId(form.parentId))

const selectedParentNode = computed(
  () => (selectedParentId.value == null ? null : nodeIndex.value.get(selectedParentId.value) || null)
)

const dialogTitle = computed(() => {
  if (dialogMode.value === 'edit') return '编辑科室'
  return selectedParentId.value == null ? '新增一级科室' : '新增子科室'
})

// 编辑时清空上级科室意味着把当前科室调整为一级科室，需要明确提示用户
const editParentCleared = computed(() => {
  if (dialogMode.value !== 'edit' || !editingNode.value) return false
  return normalizeParentId(editingNode.value.parentId) != null && selectedParentId.value == null
})

const dialogIntro = computed(() => {
  if (dialogMode.value === 'edit') {
    const name = editingNode.value?.deptName || '当前科室'
    if (editParentCleared.value) {
      return `正在编辑「${name}」；上级科室已清空，保存后将调整为一级科室。`
    }
    return `正在编辑「${name}」；科室编码创建后不可修改。`
  }
  const parent = selectedParentNode.value
  if (parent) {
    return `新科室将作为「${parent.deptName}」的下级创建，保存后会立即出现在组织目录中。`
  }
  return '新科室将作为一级科室创建；如需挂在现有科室下，可在下方选择上级科室。'
})

const parentFieldHelp = computed(() => {
  if (dialogMode.value === 'edit') {
    return editParentCleared.value
      ? '保存后将调整为一级科室；已自动排除当前科室及其所有下级。'
      : '留空保存后会调整为一级科室；已排除当前科室及其所有下级，避免成环。'
  }
  return '留空即创建为一级科室；支持按科室名称或编码搜索。'
})

const submitButtonText = computed(() => {
  if (dialogMode.value === 'edit') return '保存修改'
  return selectedParentId.value == null ? '创建一级科室' : '创建子科室'
})

const parentPlaceholder = computed(() =>
  dialogMode.value === 'edit' ? '留空则调整为一级科室' : '留空则作为一级科室'
)

function closeDialog() {
  if (!saving.value) dialogVisible.value = false
}

function handleDialogBeforeClose(done) {
  // 保存请求进行中禁止关闭，防止用户误以为已取消而后台仍写入成功
  if (saving.value) return
  done()
}

async function submit() {
  if (saving.value) return
  // 在异步校验前先锁定，避免连续点击在校验等待期间重复提交
  saving.value = true

  try {
    await formRef.value?.validate()
  } catch {
    saving.value = false
    return
  }

  const isCreate = dialogMode.value === 'create'
  const deptName = form.deptName.trim()
  const deptCode = form.deptCode.trim()
  const parentId = normalizeParentId(form.parentId)
  const sortOrder = Number.isFinite(Number(form.sortOrder)) ? Number(form.sortOrder) : 0
  const status = Number(form.status) === 0 ? 0 : 1
  const previousContextId = currentNode.value?.id ?? null

  try {
    if (isCreate) {
      const resp = await deptCreate({ deptCode, deptName, parentId, sortOrder, status })
      const createdId = resp?.data?.id == null ? null : Number(resp.data.id)
      if (status === 0) {
        ElMessage.success(`已创建「${deptName}」，禁用状态不会显示在目录中`)
      } else {
        ElMessage.success(parentId == null ? `已创建一级科室「${deptName}」` : `已创建子科室「${deptName}」`)
      }

      if (hasActiveFilter.value) {
        clearFilters()
        await nextTick()
      }
      dialogVisible.value = false
      await load({
        // 新建禁用科室时不会出现在目录里，优先保留父级或用户原先选中的上下文
        preferredId: status === 0 ? parentId ?? previousContextId : createdId ?? parentId ?? previousContextId,
        fallbackToFirst: true,
        reveal: status === 1 && createdId != null
      })
    } else {
      const editingId = currentId.value
      await deptUpdate(editingId, { deptName, parentId, sortOrder, status })
      ElMessage.success(status === 0 ? `已保存并禁用「${deptName}」` : `已保存「${deptName}」的修改`)
      dialogVisible.value = false
      await load({
        // 编辑后若被禁用，则回到它的上级；否则继续选中当前科室
        preferredId: status === 0 ? parentId : editingId,
        fallbackToFirst: true,
        reveal: status === 1
      })
    }
  } catch (error) {
    ElMessage.error(errorText(error, isCreate ? '创建科室失败，请稍后重试' : '保存修改失败，请稍后重试'))
  } finally {
    saving.value = false
  }
}

async function toggleStatus(node) {
  if (!node || statusSaving.value || deleting.value) return
  const nextStatus = node.status === 1 ? 0 : 1
  const action = nextStatus === 1 ? '启用' : '禁用'
  const message =
    nextStatus === 1
      ? `启用后，「${node.deptName}」会重新出现在可选科室列表中。`
      : `禁用后，「${node.deptName}」将不再出现在可选科室列表中，已有业务数据不会自动删除。`

  statusSaving.value = true
  try {
    await ElMessageBox.confirm(message, `${action}科室「${node.deptName}」？`, {
      confirmButtonText: `确认${action}`,
      cancelButtonText: '取消',
      type: 'warning',
      distinguishCancelAndClose: true
    })
    await deptUpdateStatus(node.id, nextStatus)
    ElMessage.success(
      nextStatus === 1 ? `已启用「${node.deptName}」` : `已禁用「${node.deptName}」，该科室已从目录中隐藏`
    )
    await load({
      preferredId: nextStatus === 1 ? node.id : null,
      fallbackToFirst: true,
      reveal: nextStatus === 1
    })
  } catch (error) {
    if (!isDismiss(error)) {
      ElMessage.error(errorText(error, `${action}科室失败，请稍后重试`))
    }
  } finally {
    statusSaving.value = false
  }
}

async function remove(node) {
  if (!node || deleting.value || statusSaving.value) return

  const childCount = node.children?.length || 0
  if (childCount > 0) {
    ElMessage.warning(`「${node.deptName}」还有 ${childCount} 个直属下级科室，请先调整或删除下级后再删除。`)
    return
  }

  deleting.value = true
  try {
    await ElMessageBox.confirm(
      '删除后不可恢复。仅当该科室没有下属科室且未关联用户时，系统才会执行删除。',
      `删除科室「${node.deptName}」？`,
      {
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        type: 'warning',
        confirmButtonClass: 'el-button--danger',
        distinguishCancelAndClose: true
      }
    )
    await deptDelete(node.id)
    ElMessage.success(`已删除「${node.deptName}」`)
    await load({
      preferredId: node.parentId ?? null,
      fallbackToFirst: true,
      reveal: true
    })
  } catch (error) {
    if (!isDismiss(error)) {
      ElMessage.error(errorText(error, '删除科室失败，请稍后重试'))
    }
  } finally {
    deleting.value = false
  }
}

function handleMoreCommand(command) {
  const node = currentNode.value
  if (!node) return
  if (command === 'toggle-status') toggleStatus(node)
  if (command === 'delete') remove(node)
}

onMounted(() => {
  load()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="heading">
        <span class="heading-icon" aria-hidden="true">
          <el-icon><OfficeBuilding /></el-icon>
        </span>
        <div class="heading-copy">
          <h1>科室管理</h1>
          <p>维护科室层级、编码与启用状态，修改后立即生效。</p>
        </div>
      </div>

      <div class="head-actions">
        <el-tooltip content="刷新科室目录" placement="bottom">
          <el-button
            circle
            :icon="RefreshRight"
            :loading="loading"
            aria-label="刷新科室目录"
            @click="load()"
          />
        </el-tooltip>
        <el-button type="primary" :icon="Plus" @click="openCreate(null)">新增一级科室</el-button>
      </div>
    </header>

    <div v-if="loadError" class="error-banner" role="alert">
      <div class="error-copy">
        <el-icon aria-hidden="true"><CircleClose /></el-icon>
        <span>{{ loadError }}</span>
      </div>
      <el-button size="small" @click="load()">重新加载</el-button>
    </div>

    <div class="workspace">
      <aside class="panel navigator" aria-label="组织目录">
        <div class="nav-head">
          <div>
            <div class="panel-eyebrow">组织目录</div>
            <div class="panel-subtitle">{{ stats.total }} 个科室 · {{ stats.root }} 个一级</div>
          </div>
          <span class="panel-mark" aria-hidden="true">
            <el-icon><Folder /></el-icon>
          </span>
        </div>

        <div class="nav-controls">
          <el-input
            v-model="filterText"
            clearable
            :prefix-icon="Search"
            placeholder="搜索科室名称或编码"
            aria-label="搜索科室名称或编码"
          />

          <div class="scope-pills" role="group" aria-label="目录范围">
            <button
              v-for="option in scopeOptions"
              :key="option.value"
              type="button"
              class="scope-pill"
              :class="{ 'is-active': scopeFilter === option.value }"
              :aria-pressed="scopeFilter === option.value"
              @click="scopeFilter = option.value"
            >
              <span>{{ option.label }}</span>
              <span class="pill-count">{{ option.count }}</span>
            </button>
          </div>
        </div>

        <div class="tree-wrap" v-loading="loading && !treeData.length">
          <el-tree
            ref="treeRef"
            :data="treeData"
            node-key="id"
            :props="treeProps"
            highlight-current
            default-expand-all
            :expand-on-click-node="false"
            :indent="16"
            :render-after-expand="false"
            :filter-node-method="filterNode"
            :empty-text="emptyTreeText"
            @node-click="handleNodeClick"
            @keydown="handleTreeKeydown"
          >
            <template #default="{ data }">
              <div class="tree-node" :class="{ 'is-disabled': data.status === 0 }">
                <span class="node-state" aria-hidden="true"></span>
                <span class="node-copy">
                  <span class="node-name" :title="data.deptName">{{ data.deptName }}</span>
                  <span class="node-code" :title="data.deptCode || '未设置编码'">
                    {{ data.deptCode || '未设置编码' }}
                  </span>
                </span>
                <span
                  v-if="data.children?.length"
                  class="node-count"
                  :aria-label="`${data.children.length} 个直属下级`"
                  :title="`${data.children.length} 个直属下级`"
                >
                  {{ data.children.length }}
                </span>
                <span v-if="data.status === 0" class="node-off">禁用</span>
              </div>
            </template>
          </el-tree>
        </div>

        <div class="nav-foot">
          <span v-if="hasActiveFilter">匹配 {{ visibleCount }} 个 / 共 {{ stats.total }} 个</span>
          <span v-else>共 {{ stats.total }} 个科室</span>
          <button v-if="hasActiveFilter" type="button" class="text-link" @click="clearFilters">
            清除筛选
          </button>
          <span v-else class="foot-hint">点击节点查看详情</span>
        </div>
      </aside>

      <section class="panel detail-panel" aria-label="科室详情">
        <template v-if="currentNode">
          <div class="detail-content">
            <div class="detail-top">
              <nav class="breadcrumb" aria-label="科室层级">
                <template v-for="(item, index) in currentPath" :key="item.id">
                  <span v-if="index > 0" class="crumb-sep" aria-hidden="true">/</span>
                  <button
                    v-if="index < currentPath.length - 1"
                    type="button"
                    class="crumb-link"
                    @click="navigateToNode(item.id)"
                  >
                    {{ item.deptName }}
                  </button>
                  <span v-else class="crumb-current" aria-current="page">{{ item.deptName }}</span>
                </template>
              </nav>
              <span class="level-chip">{{ currentDepthLabel }}</span>
            </div>

            <div class="identity-row">
              <div class="identity-main">
                <span class="identity-icon" aria-hidden="true">
                  <el-icon><OfficeBuilding /></el-icon>
                </span>
                <div class="identity-copy">
                  <div class="title-line">
                    <h2>{{ currentNode.deptName }}</h2>
                    <span class="status-badge" :class="{ 'is-off': currentNode.status === 0 }">
                      <span class="state-dot" aria-hidden="true"></span>
                      {{ currentNode.status === 1 ? '启用中' : '已禁用' }}
                    </span>
                  </div>
                  <div class="code-line">
                    <span class="code-label">科室编码</span>
                    <code>{{ currentNode.deptCode || '—' }}</code>
                  </div>
                </div>
              </div>

              <div class="detail-actions">
                <el-button
                  :icon="Plus"
                  :disabled="statusSaving || deleting"
                  @click="openCreate(currentNode)"
                >
                  新增子科室
                </el-button>
                <el-button
                  class="edit-button"
                  :icon="EditPen"
                  :disabled="statusSaving || deleting"
                  @click="openEdit(currentNode)"
                >
                  编辑科室
                </el-button>
                <el-dropdown
                  trigger="click"
                  placement="bottom-end"
                  popper-class="dept-more-menu"
                  :disabled="statusSaving || deleting"
                  @command="handleMoreCommand"
                >
                  <el-button
                    :icon="MoreFilled"
                    :loading="statusSaving || deleting"
                    aria-label="更多科室操作"
                  >
                    更多
                  </el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="toggle-status" :icon="SwitchButton">
                        {{ currentNode.status === 1 ? '禁用科室' : '启用科室' }}
                      </el-dropdown-item>
                      <el-dropdown-item command="delete" :icon="Delete" divided class="danger-item">
                        删除科室
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </div>
            </div>

            <div class="summary-grid">
              <div class="summary-item">
                <span class="summary-label">上级科室</span>
                <button
                  v-if="parentNode"
                  type="button"
                  class="summary-link"
                  @click="navigateToNode(parentNode.id)"
                >
                  <span>{{ parentNode.deptName }}</span>
                  <el-icon aria-hidden="true"><ArrowRight /></el-icon>
                </button>
                <span v-else class="summary-value summary-muted">无（一级科室）</span>
              </div>

              <div class="summary-item">
                <span class="summary-label">科室编码</span>
                <span class="summary-value summary-code">{{ currentNode.deptCode || '—' }}</span>
              </div>

              <div class="summary-item">
                <span class="summary-label">排序号</span>
                <span class="summary-value">{{ currentNode.sortOrder }}</span>
              </div>

              <div class="summary-item">
                <span class="summary-label">直属下级</span>
                <span class="summary-value">{{ directChildren.length }} 个</span>
              </div>
            </div>

            <section class="children-section">
              <div class="section-head">
                <div>
                  <h3>直属下级</h3>
                  <p>点击任一下级科室，可快速切换查看。</p>
                </div>
                <span class="section-count">{{ directChildren.length }}</span>
              </div>

              <div v-if="directChildren.length" class="children-list">
                <button
                  v-for="child in directChildren"
                  :key="child.id"
                  type="button"
                  class="child-row"
                  @click="navigateToNode(child.id)"
                >
                  <span class="child-icon" aria-hidden="true">
                    <el-icon><Folder /></el-icon>
                  </span>
                  <span class="child-copy">
                    <span class="child-name">{{ child.deptName }}</span>
                    <span class="child-code">{{ child.deptCode || '未设置编码' }}</span>
                  </span>
                  <span class="child-meta">排序 {{ child.sortOrder }}</span>
                  <span class="child-status" :class="{ 'is-off': child.status === 0 }">
                    <span class="state-dot" aria-hidden="true"></span>
                    {{ child.status === 1 ? '启用' : '禁用' }}
                  </span>
                  <el-icon class="child-arrow" aria-hidden="true"><ArrowRight /></el-icon>
                </button>
              </div>

              <div v-else class="children-empty">
                <span class="empty-orb" aria-hidden="true">
                  <el-icon><Folder /></el-icon>
                </span>
                <div class="empty-copy">
                  <div class="empty-title">这个科室还没有下级</div>
                  <div class="empty-desc">需要拆分门诊、病区或职能小组时，可直接新增子科室。</div>
                </div>
                <el-button :icon="Plus" @click="openCreate(currentNode)">新增子科室</el-button>
              </div>
            </section>
          </div>
        </template>

        <div v-else-if="!loading" class="detail-empty">
          <template v-if="loadError">
            <span class="empty-orb is-error" aria-hidden="true">!</span>
            <h2>暂时无法显示科室详情</h2>
            <p>请检查网络或稍后重试，已加载的目录不会丢失。</p>
            <el-button :icon="RefreshRight" @click="load()">重新加载</el-button>
          </template>

          <template v-else-if="!treeData.length">
            <span class="empty-orb" aria-hidden="true">
              <el-icon><OfficeBuilding /></el-icon>
            </span>
            <h2>还没有科室</h2>
            <p>先创建一级科室，再逐级补充下属科室。</p>
            <el-button type="primary" :icon="Plus" @click="openCreate(null)">新增一级科室</el-button>
          </template>

          <template v-else>
            <span class="empty-orb" aria-hidden="true">
              <el-icon><Search /></el-icon>
            </span>
            <h2>没有符合条件的科室</h2>
            <p>可更换关键词，或清除范围筛选后重新查看。</p>
            <el-button @click="clearFilters">清除筛选</el-button>
          </template>
        </div>

        <div v-else class="detail-empty" aria-live="polite">
          <span class="empty-orb" aria-hidden="true">
            <el-icon><OfficeBuilding /></el-icon>
          </span>
          <h2>正在加载科室目录</h2>
          <p>请稍候…</p>
        </div>
      </section>
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogTitle"
      width="min(580px, calc(100vw - 32px))"
      append-to-body
      destroy-on-close
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      :before-close="handleDialogBeforeClose"
    >
      <div class="dialog-body">
        <div class="dialog-context">
          <el-icon aria-hidden="true"><InfoFilled /></el-icon>
          <span>{{ dialogIntro }}</span>
        </div>

        <el-form
          ref="formRef"
          class="dept-form"
          :model="form"
          :rules="rules"
          :disabled="saving"
          label-position="top"
          @submit.prevent
        >
          <div class="form-grid">
            <el-form-item label="科室名称" prop="deptName">
              <el-input
                v-model="form.deptName"
                maxlength="100"
                placeholder="例如：心血管内科"
                autocomplete="off"
              />
            </el-form-item>

            <el-form-item label="科室编码" prop="deptCode">
              <el-input
                v-model="form.deptCode"
                maxlength="20"
                :disabled="dialogMode === 'edit' || saving"
                placeholder="例如：CARDIO_01"
                autocomplete="off"
              />
              <div class="field-help">
                {{
                  dialogMode === 'edit'
                    ? '科室编码创建后不可修改。'
                    : '最多 20 位，建议使用字母、数字、下划线或连字符。'
                }}
              </div>
            </el-form-item>

            <el-form-item class="span-2" label="上级科室">
              <el-tree-select
                v-model="form.parentId"
                :data="parentTreeOptions"
                :props="parentTreeProps"
                node-key="id"
                check-strictly
                filterable
                clearable
                default-expand-all
                :render-after-expand="false"
                :placeholder="parentPlaceholder"
                style="width: 100%"
              />
              <div class="field-help">{{ parentFieldHelp }}</div>
            </el-form-item>

            <el-form-item label="排序号">
              <el-input-number
                v-model="form.sortOrder"
                :min="0"
                :max="9999"
                controls-position="right"
                style="width: 100%"
              />
              <div class="field-help">数值越小越靠前，默认排在同级末尾。</div>
            </el-form-item>

            <el-form-item label="状态" for="">
              <el-radio-group v-model="form.status" class="status-group" aria-label="状态">
                <el-radio-button :value="1">启用</el-radio-button>
                <el-radio-button :value="0">禁用</el-radio-button>
              </el-radio-group>
              <div class="field-help">禁用后不再出现在可选科室列表中。</div>
            </el-form-item>
          </div>
        </el-form>
      </div>

      <template #footer>
        <div class="dialog-footer">
          <span class="footer-note">带 <strong>*</strong> 为必填项</span>
          <div class="footer-actions">
            <el-button :disabled="saving" @click="closeDialog">取消</el-button>
            <el-button type="primary" :loading="saving" @click="submit">
              {{ submitButtonText }}
            </el-button>
          </div>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 14px;
  color: var(--g-text);
}

.page-head {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.heading {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
}

.heading-icon {
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--g-border-strong);
  border-radius: 10px;
  background: var(--g-bg);
  color: var(--g-text);
  font-size: 20px;
  box-shadow: var(--g-shadow-sm);
}

.heading-copy {
  min-width: 0;
}

.heading-copy h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 800;
  line-height: 1.2;
  letter-spacing: -0.02em;
}

.heading-copy p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--g-text-muted);
}

.head-actions {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

.head-actions :deep(.el-button) {
  min-height: 36px;
  margin-left: 0;
}

.head-actions :deep(.el-button.is-circle) {
  width: 36px;
  padding: 0;
}

.head-actions :deep(.el-button:not(.is-circle)) {
  padding: 0 15px;
}

.error-banner {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-height: 44px;
  padding: 8px 12px 8px 14px;
  border: 1px solid var(--g-border);
  border-left: 3px solid var(--g-danger);
  border-radius: 10px;
  background: var(--g-danger-bg);
  color: var(--g-danger);
  font-size: 13px;
}

.error-copy {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

.error-copy span {
  overflow-wrap: anywhere;
}

.error-banner :deep(.el-button) {
  flex-shrink: 0;
  margin-left: 0;
}

.workspace {
  flex: 1 1 auto;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(310px, 360px) minmax(0, 1fr);
  gap: 16px;
}

.panel {
  min-width: 0;
  border: 1px solid var(--g-border);
  border-radius: 12px;
  background: var(--g-bg);
  box-shadow: var(--g-shadow-sm);
}

.navigator {
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.nav-head {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 16px 12px;
}

.panel-eyebrow {
  font-size: 13px;
  font-weight: 700;
  line-height: 1.3;
  color: var(--g-text);
}

.panel-subtitle {
  margin-top: 3px;
  font-size: 12px;
  color: var(--g-text-muted);
  font-variant-numeric: tabular-nums;
}

.panel-mark {
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  font-size: 17px;
}

.nav-controls {
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 0 16px 12px;
}

.nav-controls :deep(.el-input__wrapper) {
  min-height: 36px;
}

.scope-pills {
  display: flex;
  align-items: center;
  gap: 6px;
}

.scope-pill {
  min-height: 30px;
  padding: 0 10px;
  appearance: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--g-border);
  border-radius: 999px;
  background: var(--g-bg);
  color: var(--g-text-muted);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.scope-pill:hover {
  border-color: var(--g-border-strong);
  background: var(--g-bg-subtle);
  color: var(--g-text);
}

.scope-pill.is-active {
  border-color: var(--g-text);
  background: var(--g-text);
  color: #fff;
  font-weight: 600;
}

.pill-count {
  min-width: 16px;
  text-align: center;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  opacity: 0.72;
}

.tree-wrap {
  flex: 1 1 auto;
  min-height: 0;
  overflow: auto;
  padding: 4px 0 8px;
  border-top: 1px solid var(--g-border);
  scrollbar-width: thin;
  scrollbar-color: var(--g-border-strong) transparent;
}

.tree-wrap::-webkit-scrollbar,
.detail-panel::-webkit-scrollbar {
  width: 8px;
  height: 8px;
}

.tree-wrap::-webkit-scrollbar-thumb,
.detail-panel::-webkit-scrollbar-thumb {
  border: 2px solid transparent;
  border-radius: 999px;
  background: var(--g-border-strong);
  background-clip: content-box;
}

.tree-wrap::-webkit-scrollbar-track,
.detail-panel::-webkit-scrollbar-track {
  background: transparent;
}

.tree-wrap :deep(.el-tree) {
  background: transparent;
  color: var(--g-text);
  --el-tree-node-hover-bg-color: transparent;
}

.tree-wrap :deep(.el-tree:focus-visible) {
  outline: 2px solid var(--g-text);
  outline-offset: -2px;
  border-radius: 6px;
}

.tree-wrap :deep(.el-tree-node[role="treeitem"]:focus-visible > .el-tree-node__content) {
  outline: 2px solid var(--g-text);
  outline-offset: -2px;
}

.tree-wrap :deep(.el-tree-node__content) {
  height: 54px;
  margin: 2px 8px;
  padding-right: 8px !important;
  border-radius: 8px;
  background: transparent;
  transition: background-color 0.15s ease;
}

.tree-wrap :deep(.el-tree-node__content:hover) {
  background: var(--g-bg-subtle);
}

.tree-wrap :deep(.el-tree-node.is-current > .el-tree-node__content) {
  background: var(--g-bg-muted);
  box-shadow: inset 3px 0 0 var(--g-text);
}

.tree-wrap :deep(.el-tree-node__expand-icon) {
  padding: 6px;
  color: var(--g-text-faint);
  font-size: 13px;
}

.tree-wrap :deep(.el-tree-node__expand-icon:hover) {
  color: var(--g-text);
}

.tree-wrap :deep(.el-tree-node__expand-icon.is-leaf) {
  color: transparent;
  cursor: default;
}

.tree-wrap :deep(.el-tree__empty-text) {
  padding: 28px 16px;
  color: var(--g-text-muted);
  font-size: 13px;
}

.tree-node {
  flex: 1 1 auto;
  min-width: 0;
  height: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding-right: 2px;
}

.node-state {
  width: 6px;
  height: 6px;
  flex: 0 0 auto;
  border-radius: 50%;
  background: var(--g-success);
  box-shadow: 0 0 0 3px var(--g-success-bg);
}

.tree-node.is-disabled .node-state {
  background: var(--g-text-faint);
  box-shadow: 0 0 0 3px var(--g-bg-muted);
}

.node-copy {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
  line-height: 1.3;
}

.node-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 14px;
  font-weight: 500;
  color: var(--g-text);
}

.node-code {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: var(--g-font-mono);
  font-size: 11px;
  color: var(--g-text-faint);
}

.tree-wrap :deep(.el-tree-node.is-current > .el-tree-node__content) .node-name {
  font-weight: 700;
}

.node-count {
  min-width: 22px;
  height: 20px;
  padding: 0 6px;
  flex: 0 0 auto;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 999px;
  background: var(--g-bg-muted);
  color: var(--g-text-muted);
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tree-wrap :deep(.el-tree-node.is-current > .el-tree-node__content) .node-count {
  background: var(--g-bg);
  color: var(--g-text-secondary);
  box-shadow: inset 0 0 0 1px var(--g-border-strong);
}

.node-off {
  flex-shrink: 0;
  font-size: 11px;
  font-weight: 600;
  color: var(--g-text-faint);
}

.nav-foot {
  flex-shrink: 0;
  min-height: 42px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 16px;
  border-top: 1px solid var(--g-border);
  background: var(--g-bg-subtle);
  color: var(--g-text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.foot-hint {
  color: var(--g-text-faint);
}

.text-link {
  appearance: none;
  border: 0;
  padding: 4px 0;
  background: transparent;
  color: var(--g-text);
  font: inherit;
  font-weight: 600;
  cursor: pointer;
}

.text-link:hover {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.detail-panel {
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: auto;
  scrollbar-width: thin;
  scrollbar-color: var(--g-border-strong) transparent;
}

.detail-content {
  flex: 1 1 auto;
  min-height: 100%;
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 20px 24px 28px;
}

.detail-top {
  min-height: 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.breadcrumb {
  min-width: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12px;
}

.crumb-link {
  appearance: none;
  border: 0;
  padding: 2px 0;
  background: transparent;
  color: var(--g-text-muted);
  font: inherit;
  cursor: pointer;
}

.crumb-link:hover {
  color: var(--g-text);
  text-decoration: underline;
  text-underline-offset: 3px;
}

.crumb-current {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--g-text-secondary);
  font-weight: 600;
}

.crumb-sep {
  color: var(--g-text-faint);
}

.level-chip {
  flex-shrink: 0;
  height: 24px;
  padding: 0 9px;
  display: inline-flex;
  align-items: center;
  border-radius: 999px;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  font-size: 11px;
  font-weight: 600;
}

.identity-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
}

.identity-main {
  min-width: 0;
  display: flex;
  align-items: flex-start;
  gap: 14px;
}

.identity-icon {
  width: 48px;
  height: 48px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--g-border);
  border-radius: 12px;
  background: var(--g-bg-muted);
  color: var(--g-text);
  font-size: 23px;
}

.identity-copy {
  min-width: 0;
}

.title-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
}

.title-line h2 {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  line-height: 1.25;
  letter-spacing: -0.02em;
  color: var(--g-text);
  overflow-wrap: anywhere;
}

.status-badge,
.child-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
  color: var(--g-success);
  font-weight: 600;
}

.status-badge {
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  background: var(--g-success-bg);
  font-size: 11px;
}

.status-badge.is-off,
.child-status.is-off {
  background: var(--g-bg-muted);
  color: var(--g-text-muted);
}

.state-dot {
  width: 6px;
  height: 6px;
  flex: 0 0 auto;
  border-radius: 50%;
  background: currentColor;
}

.code-line {
  margin-top: 7px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.code-label {
  font-size: 12px;
  color: var(--g-text-muted);
}

.code-line code {
  height: 22px;
  padding: 0 7px;
  display: inline-flex;
  align-items: center;
  border-radius: 5px;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  font-family: var(--g-font-mono);
  font-size: 12px;
}

.detail-actions {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
}

.detail-actions :deep(.el-button) {
  min-height: 36px;
  margin-left: 0;
}

.detail-actions .edit-button {
  border-color: var(--g-text);
  color: var(--g-text);
  font-weight: 600;
}

.detail-actions .edit-button:hover,
.detail-actions .edit-button:focus-visible {
  border-color: var(--g-text);
  background: var(--g-bg-muted);
  color: var(--g-text);
}

/* 下拉菜单通过 Teleport 挂载到 body，需要用全局选择器保留危险操作样式 */
:global(.dept-more-menu .danger-item) {
  color: var(--g-danger) !important;
}

:global(.dept-more-menu .danger-item:hover),
:global(.dept-more-menu .danger-item:focus) {
  background: var(--g-danger-bg) !important;
  color: var(--g-danger) !important;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.summary-item {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 13px 14px;
  border: 1px solid var(--g-border);
  border-radius: 10px;
  background: var(--g-bg-subtle);
}

.summary-label {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--g-text-muted);
}

.summary-value {
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--g-text);
  overflow-wrap: anywhere;
}

.summary-code {
  font-family: var(--g-font-mono);
  font-size: 12.5px;
}

.summary-muted {
  color: var(--g-text-muted);
  font-weight: 500;
}

.summary-link {
  appearance: none;
  border: 0;
  padding: 0;
  max-width: 100%;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  background: transparent;
  color: var(--g-text);
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  text-align: left;
  cursor: pointer;
}

.summary-link span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.summary-link .el-icon {
  flex-shrink: 0;
  color: var(--g-text-muted);
  font-size: 13px;
}

.summary-link:hover {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.children-section {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.section-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  padding-top: 2px;
}

.section-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  line-height: 1.35;
}

.section-head p {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--g-text-muted);
}

.section-count {
  min-width: 28px;
  height: 24px;
  padding: 0 9px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 999px;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  font-size: 12px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.children-list {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--g-border);
  border-radius: 10px;
  background: var(--g-bg);
}

.child-row {
  width: 100%;
  min-height: 58px;
  padding: 11px 14px;
  appearance: none;
  display: flex;
  align-items: center;
  gap: 12px;
  border: 0;
  border-bottom: 1px solid var(--g-border);
  border-radius: 0;
  background: var(--g-bg);
  color: var(--g-text);
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.15s ease;
}

.child-row:last-child {
  border-bottom: 0;
}

.child-row:hover {
  background: var(--g-bg-subtle);
}

.child-row:focus-visible {
  position: relative;
  z-index: 1;
  outline-offset: -2px;
}

.child-icon {
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  font-size: 15px;
}

.child-copy {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.child-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13.5px;
  font-weight: 600;
}

.child-code {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: var(--g-font-mono);
  font-size: 11px;
  color: var(--g-text-faint);
}

.child-meta {
  flex-shrink: 0;
  color: var(--g-text-muted);
  font-size: 11.5px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.child-status {
  flex-shrink: 0;
  font-size: 11.5px;
}

.child-arrow {
  flex-shrink: 0;
  color: var(--g-text-faint);
  font-size: 14px;
  transition: transform 0.15s ease, color 0.15s ease;
}

.child-row:hover .child-arrow {
  color: var(--g-text);
  transform: translateX(2px);
}

.children-empty {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px;
  border: 1px dashed var(--g-border-strong);
  border-radius: 10px;
  background: var(--g-bg-subtle);
}

.empty-orb {
  width: 38px;
  height: 38px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--g-bg-muted);
  color: var(--g-text-muted);
  font-size: 18px;
}

.empty-copy {
  flex: 1 1 auto;
  min-width: 0;
}

.empty-title {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--g-text);
}

.empty-desc {
  margin-top: 3px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--g-text-muted);
}

.children-empty :deep(.el-button) {
  flex-shrink: 0;
  margin-left: 0;
}

.detail-empty {
  flex: 1 1 auto;
  min-height: 420px;
  padding: 40px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  text-align: center;
}

.detail-empty .empty-orb {
  width: 52px;
  height: 52px;
  font-size: 24px;
}

.detail-empty .empty-orb.is-error {
  background: var(--g-danger-bg);
  color: var(--g-danger);
  font-size: 20px;
  font-weight: 800;
}

.detail-empty h2 {
  margin: 6px 0 0;
  font-size: 16px;
  font-weight: 700;
}

.detail-empty p {
  max-width: 340px;
  margin: 0 0 6px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--g-text-muted);
}

.dialog-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.dialog-context {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--g-bg-muted);
  color: var(--g-text-secondary);
  font-size: 12.5px;
  line-height: 1.55;
}

.dialog-context .el-icon {
  flex-shrink: 0;
  margin-top: 2px;
  color: var(--g-text-muted);
  font-size: 15px;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 14px;
}

.span-2 {
  grid-column: 1 / -1;
}

.dept-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.dept-form :deep(.el-form-item__label) {
  margin-bottom: 6px !important;
  line-height: 1.3 !important;
}

.dept-form :deep(.el-input__wrapper),
.dept-form :deep(.el-select__wrapper) {
  min-height: 36px;
}

.dept-form :deep(.el-select__wrapper) {
  border-radius: var(--g-radius) !important;
  box-shadow: 0 0 0 1px var(--g-border-strong) !important;
}

.dept-form :deep(.el-select__wrapper.is-focused) {
  box-shadow: 0 0 0 1.5px var(--g-text) !important;
}

.field-help {
  width: 100%;
  margin-top: 5px;
  color: var(--g-text-muted);
  font-size: 11.5px;
  line-height: 1.45;
}

.status-group {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.status-group :deep(.el-radio-button),
.status-group :deep(.el-radio-button__inner) {
  width: 100%;
}

.status-group :deep(.el-radio-button__inner) {
  height: 32px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.dialog-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.footer-note {
  color: var(--g-text-muted);
  font-size: 12px;
}

.footer-note strong {
  color: var(--g-danger);
}

.footer-actions {
  display: flex;
  gap: 8px;
}

.footer-actions :deep(.el-button) {
  min-height: 36px;
  margin-left: 0;
  padding: 0 16px;
}

.scope-pill:focus-visible,
.text-link:focus-visible,
.crumb-link:focus-visible,
.summary-link:focus-visible,
.child-row:focus-visible {
  outline: 2px solid var(--g-text);
  outline-offset: 2px;
}

.page :deep(.el-button:focus-visible) {
  outline: 2px solid var(--g-text);
  outline-offset: 2px;
}

@media (max-width: 1060px) {
  .page {
    height: auto;
    min-height: 100%;
  }

  .workspace {
    flex: 0 0 auto;
    grid-template-columns: 1fr;
  }

  .navigator {
    height: min(440px, 55vh);
    min-height: 320px;
  }

  .detail-panel {
    min-height: 480px;
    overflow: visible;
  }
}

@media (max-width: 760px) {
  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .identity-row {
    flex-direction: column;
    gap: 14px;
  }

  .detail-actions {
    width: 100%;
    justify-content: flex-start;
  }
}

@media (max-width: 560px) {
  .page {
    gap: 12px;
  }

  .page-head {
    flex-direction: column;
    align-items: flex-start;
  }

  .heading-icon {
    width: 36px;
    height: 36px;
    font-size: 18px;
  }

  .heading-copy h1 {
    font-size: 19px;
  }

  .head-actions {
    width: 100%;
  }

  .head-actions :deep(.el-button) {
    min-height: 44px;
  }

  .head-actions :deep(.el-button.is-circle) {
    width: 44px;
    flex: 0 0 44px;
    padding: 0;
  }

  .head-actions :deep(.el-button:not(.is-circle)) {
    flex: 1 1 auto;
  }

  .panel {
    border-radius: 10px;
  }

  .nav-controls :deep(.el-input__wrapper) {
    min-height: 44px;
  }

  .scope-pill {
    min-height: 40px;
    flex: 1 1 0;
    justify-content: center;
    padding: 0 8px;
  }

  .tree-wrap :deep(.el-tree-node__content) {
    height: 58px;
  }

  .nav-foot {
    min-height: 46px;
  }

  .detail-content {
    gap: 16px;
    padding: 16px;
  }

  .identity-icon {
    width: 42px;
    height: 42px;
    font-size: 20px;
  }

  .title-line h2 {
    font-size: 20px;
  }

  .detail-actions {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }

  .detail-actions :deep(.el-dropdown) {
    width: 100%;
  }

  .detail-actions :deep(.el-button) {
    width: 100%;
    min-height: 44px;
    padding: 0 8px;
  }

  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .children-empty {
    align-items: flex-start;
    flex-wrap: wrap;
  }

  .children-empty :deep(.el-button) {
    width: 100%;
    min-height: 44px;
  }

  .child-row {
    min-height: 60px;
    padding: 11px 12px;
  }

  .child-meta {
    display: none;
  }

  .detail-empty {
    min-height: 360px;
    padding: 32px 16px;
  }

  .form-grid {
    grid-template-columns: 1fr;
  }

  .span-2 {
    grid-column: auto;
  }

  .dialog-footer {
    flex-direction: column;
    align-items: flex-start;
  }

  .footer-actions {
    width: 100%;
  }

  .footer-actions :deep(.el-button) {
    flex: 1 1 0;
    min-height: 44px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .scope-pill,
  .tree-wrap :deep(.el-tree-node__content),
  .child-row,
  .child-arrow {
    transition: none !important;
  }
}
</style>
