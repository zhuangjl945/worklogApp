<script setup>
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Finished, Document, Printer, Download, CircleCheck, Warning, MagicStick, Picture } from '@element-plus/icons-vue'
import { inspectionToday, inspectionSave } from '../api/inspection'
import { openInspectionPrint } from '../utils/inspectionPrint'
import { exportInspectionDetail } from '../utils/inspectionExcel'
import { uploadToOss, tryDeleteOssObject, parseFileUrlList, toOssKey } from '../utils/oss'
import { ensureSignedUrls, signedUrl, signedList } from '../utils/ossView'

const router = useRouter()
const loading = ref(false)
const saving = ref(false)
const groups = ref([])
const todayRecord = ref(null)
const formItems = reactive({})
const activeGroupId = ref(null)
const subgroupName = ref('')
const remark = ref('')
// 正在上传附件的模板项 id（同一时刻只传一张）
const uploadingId = ref(null)
// 已落库（草稿/已提交）附件的 key 集合：移除时不能立即删 OSS（服务端引用检查会拒删），
// 要等保存成功、明细行重插后再清理，与工作记录页 removedUrls 同一套路
const savedKeys = ref(new Set())
// 最近聚焦/上传过的异常项 id：焦点不在输入框时粘贴截图，图片归到这一项
const lastAbnormalTplId = ref(null)

const submitted = computed(() => todayRecord.value?.record?.status === 2)
const todayText = computed(() => {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
})
const submittedGroups = computed(() => {
  const out = []
  const map = new Map()
  for (const item of todayRecord.value?.items || []) {
    const groupName = item.groupName || '其他'
    const subgroupName = item.subgroupName || '其他检查'
    const key = `${groupName} / ${subgroupName}`
    if (!map.has(key)) {
      map.set(key, [])
      out.push({ groupName, subgroupName, items: map.get(key) })
    }
    map.get(key).push(item)
  }
  return out
})
const totalItems = computed(() => groups.value.reduce((n, g) => n + (g.items?.length || 0), 0))
const filledCount = computed(() => groups.value.reduce((n, g) => n + (g.items || []).filter((tpl) => [1, 2, 3].includes(formItems[tpl.id]?.result)).length, 0))
const abnormalCount = computed(() => groups.value.reduce((n, g) => n + (g.items || []).filter((tpl) => formItems[tpl.id]?.result === 2).length, 0))
const progress = computed(() => totalItems.value ? Math.round(filledCount.value / totalItems.value * 100) : 0)
const activeGroup = computed(() => groups.value.find((group) => group.id === activeGroupId.value) || null)
const activeItems = computed(() => activeGroup.value?.items || [])

const activeSubgroups = computed(() => {
  const buckets = new Map()
  for (const item of activeItems.value) {
    const name = item.subgroupName || '其他检查'
    if (!buckets.has(name)) buckets.set(name, [])
    buckets.get(name).push(item)
  }
  return [...buckets.entries()].map(([name, items]) => ({ name, items }))
})
const activeCompleted = computed(() => activeItems.value.filter((item) => [1, 2, 3].includes(formItems[item.id]?.result)).length)
const activeAbnormal = computed(() => activeItems.value.filter((item) => formItems[item.id]?.result === 2).length)
const activePending = computed(() => Math.max(activeItems.value.length - activeCompleted.value, 0))
const currentSubgroup = computed(() =>
  activeSubgroups.value.find(group => group.name === subgroupName.value) || activeSubgroups.value[0]
)

async function load() {
  loading.value = true
  try {
    const data = (await inspectionToday()).data || {}
    groups.value = data.groups || []
    todayRecord.value = data.record || null
    remark.value = todayRecord.value?.record?.remark || ''
    if (!activeGroupId.value || !groups.value.some((group) => group.id === activeGroupId.value)) activeGroupId.value = groups.value[0]?.id || null
    const firstSubgroup = groups.value.find((group) => group.id === activeGroupId.value)?.items?.[0]?.subgroupName || '其他检查'
    if (!subgroupName.value) subgroupName.value = firstSubgroup
    for (const group of groups.value) {
      for (const tpl of group.items || []) {
        if (!formItems[tpl.id]) formItems[tpl.id] = { result: null, valueText: '', abnormalDesc: '', imageKeys: [] }
      }
    }
    const signKeys = []
    for (const item of todayRecord.value?.items || []) {
      const keys = parseFileUrlList(item.imageUrls)
      signKeys.push(...keys)
      const slot = formItems[item.templateItemId]
      if (slot) {
        slot.result = item.result || null
        slot.valueText = item.valueText || ''
        slot.abnormalDesc = item.abnormalDesc || ''
        slot.imageKeys = keys.map((k) => toOssKey(k)).filter(Boolean)
      }
    }
    savedKeys.value = new Set(signKeys.map((k) => toOssKey(k)).filter(Boolean))
    // 已提交只读表格的缩略图要签名地址，这里一次性预热
    if (signKeys.length) ensureSignedUrls(signKeys)
  } catch (e) {
    ElMessage.error(e?.message || '加载今日巡检失败')
  } finally {
    loading.value = false
  }
}

function buildPayload(status) {
  const items = []
  for (const group of groups.value) {
    for (const tpl of group.items || []) {
      const value = formItems[tpl.id] || {}
      items.push({ templateItemId: tpl.id, result: value.result || 0, valueText: value.valueText || null, abnormalDesc: value.abnormalDesc || null, imageKeys: value.imageKeys?.length ? value.imageKeys : null })
    }
  }
  return { status, remark: remark.value || null, items }
}

async function saveDraft() {
  saving.value = true
  try {
    await inspectionSave(buildPayload(1))
    cleanupRemovedImages()
    ElMessage.success('草稿已保存')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally { saving.value = false }
}

async function submit() {
  let abnormal = 0
  for (const group of groups.value) {
    for (const tpl of group.items || []) {
      const value = formItems[tpl.id] || {}
      if (!value.result) { locateItem(group, tpl); ElMessage.warning(`「${tpl.itemName}」尚未选择结果`); return }
      if (value.result === 2) {
        if (!String(value.abnormalDesc || '').trim()) { locateItem(group, tpl); ElMessage.warning(`「${tpl.itemName}」为异常，请填写异常说明`); return }
        abnormal++
      }
    }
  }
  try {
    await ElMessageBox.confirm(abnormal > 0 ? `本次巡检有 ${abnormal} 项异常，提交后内容不可修改，确认提交？` : '提交后内容不可修改，确认提交今日巡检？', '提交巡检', { confirmButtonText: '确认提交', cancelButtonText: '再检查一下', type: 'warning' })
  } catch { return }
  saving.value = true
  try {
    await inspectionSave(buildPayload(2))
    cleanupRemovedImages()
    ElMessage.success('今日巡检已提交')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '提交失败')
  } finally { saving.value = false }
}

// --- 异常项附件（与工作记录同一套路：直传 OSS，字段存 objectKey 的 JSON 数组）---
async function uploadImageFor(tpl, file) {
  const slot = formItems[tpl.id]
  if (!slot) return
  if (slot.imageKeys.length >= 5) { ElMessage.error('每个巡检项最多上传 5 张图片'); return }
  if (file.size > 2 * 1024 * 1024) { ElMessage.error('单张图片大小不能超过 2MB'); return }
  if (uploadingId.value) { ElMessage.warning('有图片正在上传，请稍候再试'); return }
  uploadingId.value = tpl.id
  lastAbnormalTplId.value = tpl.id
  try {
    const url = await uploadToOss(file, 'inspection')
    const key = toOssKey(url)
    if (key && !slot.imageKeys.includes(key)) slot.imageKeys.push(key)
    ensureSignedUrls([key])
  } catch (e) {
    ElMessage.error(e?.message || '上传失败')
  } finally { uploadingId.value = null }
}

async function onPickImage(tpl, uploadFile) {
  const file = uploadFile?.raw
  if (file) await uploadImageFor(tpl, file)
}

/** 从剪贴板事件里取第一张图片文件；没有图片返回 null（纯文本粘贴不受影响） */
function clipboardImage(event) {
  for (const item of event.clipboardData?.items || []) {
    if (item.kind === 'file' && item.type && item.type.startsWith('image/')) return item.getAsFile()
  }
  return null
}

/** 异常说明输入框里 Ctrl+V：截图直接进该项附件（与工作记录页 onPaste 同套路） */
function onPasteImage(tpl, event) {
  const file = clipboardImage(event)
  if (!file) return
  event.preventDefault()
  uploadImageFor(tpl, file)
}

/** 页面级兜底：焦点不在输入框时粘贴截图，归到最近聚焦的异常项 */
function onPagePaste(event) {
  if (submitted.value || event.defaultPrevented) return
  const file = clipboardImage(event)
  if (!file) return
  const t = event.target
  // 其他输入框（实测值、整单备注）里的粘贴不劫持；异常说明框已由 onPasteImage 处理
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return
  event.preventDefault()
  const tpl = currentSubgroup.value?.items.find(item => item.id === lastAbnormalTplId.value)
  if (!tpl || formItems[tpl.id]?.result !== 2) {
    ElMessage.warning('请先点击某个异常项的「异常说明」输入框，再粘贴截图')
    return
  }
  uploadImageFor(tpl, file)
}

function removeImage(tpl, key) {
  const slot = formItems[tpl.id]
  if (!slot) return
  slot.imageKeys = slot.imageKeys.filter((k) => k !== key)
  // 还没落库的新上传：无业务引用，可以立即清理；
  // 已落库的：现在删会被服务端引用检查拒掉，留给保存成功后的 cleanupRemovedImages
  if (!savedKeys.value.has(key)) tryDeleteOssObject(key)
}

/** 保存成功后清理「原来有、现在没有」的附件（此时明细已重插，旧 key 不再被引用） */
function cleanupRemovedImages() {
  const kept = new Set()
  for (const group of groups.value) {
    for (const tpl of group.items || []) {
      for (const k of formItems[tpl.id]?.imageKeys || []) kept.add(k)
    }
  }
  for (const k of savedKeys.value) {
    if (!kept.has(k)) tryDeleteOssObject(k)
  }
}

function itemImages(row) {
  return parseFileUrlList(row?.imageUrls)
}

function markAllNormal() {
  for (const group of groups.value) for (const tpl of group.items || []) if (formItems[tpl.id] && !formItems[tpl.id].result) formItems[tpl.id].result = 1
  ElMessage.info('未填写的项已标记为正常，请逐项核对后再提交')
}
function selectGroup(id) {
  activeGroupId.value = id
  selectSubgroup('')
}
function selectSubgroup(name) {
  subgroupName.value = name
  lastAbnormalTplId.value = null
}
function rememberTarget(item) {
  lastAbnormalTplId.value = formItems[item.id].result === 2 ? item.id : null
}
function onResultChange(item, result) {
  rememberTarget(item)
  if (result === 2) return
  const slot = formItems[item.id]
  if (!slot) return
  const keys = [...slot.imageKeys]
  slot.imageKeys = []
  slot.abnormalDesc = ''
  for (const key of keys) {
    if (!savedKeys.value.has(key)) tryDeleteOssObject(key)
  }
}
function locateItem(group, item) {
  selectGroup(group.id)
  selectSubgroup(activeSubgroups.value.find(bucket => bucket.items.includes(item))?.name)
  nextTick(() => {
    const row = document.getElementById('inspection-row-' + item.id)
    row?.scrollIntoView({ block: 'center' })
    row?.querySelector('textarea, input[type="radio"]')?.focus({ preventScroll: true })
  })
}
function groupFilledCount(group) {
  return (group.items || []).filter((item) => [1, 2, 3].includes(formItems[item.id]?.result)).length
}
function printToday() { if (todayRecord.value) { const result = openInspectionPrint([todayRecord.value]); if (!result.ok) ElMessage.warning(result.message) } }
function exportToday() { if (todayRecord.value) exportInspectionDetail([todayRecord.value], `日常巡检_${todayText.value}`) }
onMounted(() => { load(); window.addEventListener('paste', onPagePaste) })
onUnmounted(() => window.removeEventListener('paste', onPagePaste))
</script>

<template>
  <div class="inspection-page" v-loading="loading">
    <header class="hero">
      <div class="hero-main">
        <div class="title-row"><div class="title-icon"><el-icon><Finished /></el-icon></div><div><h1>日常巡检</h1><p class="hero-date">{{ todayText }}</p></div></div>
      </div>
      <div class="hero-actions">
        <el-button class="ghost-button" :icon="Document" @click="router.push('/inspection/records')">历史记录</el-button>
        <template v-if="submitted"><el-button class="ghost-button" :icon="Printer" @click="printToday">打印</el-button><el-button class="ghost-button" :icon="Download" @click="exportToday">导出 Excel</el-button></template>
        <template v-else><el-button class="ghost-button" @click="markAllNormal"><el-icon><MagicStick /></el-icon>快速标记正常</el-button><el-button :loading="saving" @click="saveDraft">保存草稿</el-button><el-button class="submit-button" type="primary" :loading="saving" @click="submit">提交巡检 <span>⌘ ↵</span></el-button></template>
      </div>
    </header>

    <main class="workspace">
      <section v-if="!submitted" class="progress-panel"><div class="progress-copy"><div class="progress-title"><span>今日进度</span><strong>{{ filledCount }} <em>/ {{ totalItems }}</em></strong></div><div class="progress-caption">{{ progress === 100 ? '全部项目已完成，可以提交' : '逐项确认现场状态，异常项记得补充说明' }}</div></div><div class="progress-track"><span :style="{ width: `${progress}%` }" /></div><div class="progress-percent">{{ progress }}<small>%</small></div><div class="stat-chip"><el-icon><Warning /></el-icon><b>{{ abnormalCount }}</b> 项异常</div></section>
      <el-alert v-else class="submitted-alert" type="success" :closable="false" show-icon title="今日巡检已提交，内容已锁定。如需补充说明，请联系复核人。" />

      <template v-if="submitted">
        <div class="submitted-grid">
        <section v-for="group in submittedGroups" :key="group.groupName + group.subgroupName" class="group-card read-only-card"><div class="group-heading"><div><span class="group-kicker">{{ group.groupName }} / 检查分组</span><h2>{{ group.subgroupName }}</h2></div><span class="group-count">{{ group.items.length }} 项</span></div><el-table :data="group.items" class="inspection-table" size="small"><el-table-column prop="itemName" label="巡检项" min-width="100" /><el-table-column prop="checkPoints" label="巡检要点" min-width="170" show-overflow-tooltip /><el-table-column label="结果" width="76" align="center"><template #default="{ row }"><el-tag v-if="row.result === 2" type="danger">异常</el-tag><el-tag v-else-if="row.result === 3" type="info">不适用</el-tag><el-tag v-else type="success">正常</el-tag></template></el-table-column><el-table-column label="实测值" width="96" align="center"><template #default="{ row }">{{ row.valueText || '—' }}</template></el-table-column><el-table-column prop="abnormalDesc" label="异常说明" min-width="120" show-overflow-tooltip /><el-table-column label="附件" width="90" align="center"><template #default="{ row }"><div v-if="itemImages(row).length" class="attach-thumbs"><el-image v-for="(u, i) in itemImages(row)" :key="u" :src="signedUrl(u)" :preview-src-list="signedList(itemImages(row))" :initial-index="i" preview-teleported fit="cover" class="thumb-img" /></div><span v-else>—</span></template></el-table-column></el-table></section>
        </div>
        <section v-if="todayRecord?.record?.remark" class="remark-card"><span>整单备注</span><p>{{ todayRecord.record.remark }}</p></section>
      </template>

      <template v-else>
        <div class="category-bar"><span class="category-label">检查分类</span><nav class="group-tabs" aria-label="巡检分组">
          <button v-for="(group, groupIndex) in groups" :key="group.id" class="group-tab" :class="{ active: activeGroupId === group.id }" type="button" @click="selectGroup(group.id)">
            <span class="tab-index">0{{ groupIndex + 1 }}</span><span>{{ group.groupName }}</span><b>{{ groupFilledCount(group) }}/{{ group.items?.length || 0 }}</b>
          </button>
        </nav></div>
        <section class="split-checker">
          <aside class="item-list" aria-label="检查分组">
            <div class="panel-bar"><h2>{{ activeGroup?.groupName || '检查分组' }}</h2>{{ activeItems.length }} 项</div>
            <button v-for="group in activeSubgroups" :key="group.name" type="button"
              class="subgroup-choice" :aria-pressed="group === currentSubgroup"
              @click="selectSubgroup(group.name)">
              <b>{{ group.name }}</b>
              <span>{{ groupFilledCount(group) }} / {{ group.items.length }}</span>
            </button>
          </aside>

          <section class="entry-panel">
            <template v-if="currentSubgroup">
              <div class="panel-bar">
                <h2>{{ currentSubgroup.name }}</h2>
                <span>已填 {{ groupFilledCount(currentSubgroup) }} / {{ currentSubgroup.items.length }}</span>
              </div>
              <div class="entry-grid column-titles" aria-hidden="true">
                <span>检查项及要点</span><span>检查结果</span><span>实测值（选填）</span>
              </div>
              <article v-for="item in currentSubgroup.items" :key="item.id" :id="'inspection-row-' + item.id"
                class="entry-grid check-entry" :class="{ exception: formItems[item.id].result === 2 }"
                @focusin="rememberTarget(item)" @click="rememberTarget(item)">
                <div class="check-copy">
                  <b>{{ item.itemName }}</b>
                  <small v-if="item.checkPoints">{{ item.checkPoints }}</small>
                </div>
                <el-radio-group v-model="formItems[item.id].result" :aria-label="item.itemName + '检查结果'"
                  class="result-picker" @change="onResultChange(item, $event)">
                  <el-radio-button :value="1"><el-icon><CircleCheck /></el-icon>正常</el-radio-button>
                  <el-radio-button :value="2"><el-icon><Warning /></el-icon>异常</el-radio-button>
                  <el-radio-button :value="3">不适用</el-radio-button>
                </el-radio-group>
                <el-input v-model="formItems[item.id].valueText" :aria-label="item.itemName + '实测值'"
                  :placeholder="item.valueUnit ? '实测值 · ' + item.valueUnit : '实测值（选填）'" clearable />
                <div v-if="formItems[item.id].result === 2" class="exception-info">
                  <el-input v-model="formItems[item.id].abnormalDesc" type="textarea" :autosize="{ minRows: 1, maxRows: 4 }"
                    :aria-label="item.itemName + '异常说明'" maxlength="500" placeholder="异常说明（必填），可粘贴截图"
                    @paste="onPasteImage(item, $event)" />
                  <div class="attach-row">
                    <el-upload :auto-upload="false" :show-file-list="false" accept="image/*"
                      :on-change="file => onPickImage(item, file)">
                      <el-button size="small" :icon="Picture" :loading="uploadingId === item.id"
                        :disabled="formItems[item.id].imageKeys.length >= 5">附件照片</el-button>
                    </el-upload>
                    <div v-for="(key, index) in formItems[item.id].imageKeys" :key="key" class="attach-thumb">
                      <el-image v-if="signedUrl(key)" :src="signedUrl(key)" :preview-src-list="signedList(formItems[item.id].imageKeys)"
                        :initial-index="index" preview-teleported fit="cover" class="thumb-img" />
                      <div v-else class="thumb-img thumb-loading">…</div>
                      <button type="button" class="thumb-remove" aria-label="移除照片" @click="removeImage(item, key)">×</button>
                    </div>
                    <span class="attach-tip">最多 5 张 · 单张 ≤2MB</span>
                  </div>
                </div>
              </article>
            </template>
            <el-empty v-else description="暂无巡检项目" />
          </section>
          <aside class="summary-panel"><div class="summary-heading"><span>巡检统计</span><span class="summary-icon">▥</span></div><div class="summary-stat success"><span>已完成</span><b>{{ activeCompleted }}</b></div><div class="summary-stat pending"><span>待检查</span><b>{{ activePending }}</b></div><div class="summary-stat warning"><span>异常</span><b>{{ activeAbnormal }}</b></div><div class="summary-divider" /><div class="summary-progress-title"><span>检查进度</span><b>{{ activeItems.length ? Math.round(activeCompleted / activeItems.length * 100) : 0 }}%</b></div><div class="summary-progress"><span :style="{ width: `${activeItems.length ? activeCompleted / activeItems.length * 100 : 0}%` }" /></div><div class="summary-context"><span>当前分类</span><b>{{ activeGroup?.groupName || '—' }}</b><span>分类总数</span><b>{{ activeItems.length }}</b><span>已完成</span><b>{{ activeCompleted }}</b><span>待检查</span><b>{{ activePending }}</b><span>异常</span><b class="warning-text">{{ activeAbnormal }}</b></div></aside>
                </section>
        <section class="remark-card edit-remark-card"><div class="remark-label"><span>整单备注</span><small>选填</small></div><el-input v-model="remark" type="textarea" :rows="2" maxlength="500" show-word-limit placeholder="记录整体情况、交接事项或需要跟进的内容…" /><div class="mobile-actions"><el-button :loading="saving" @click="saveDraft">保存草稿</el-button><el-button class="submit-button" type="primary" :loading="saving" @click="submit">提交巡检</el-button></div></section>
      </template>
    </main>
  </div>
</template>

<style scoped>
:global(body) { background: #f5f7f9; }
.inspection-page { min-height: 100vh; color: #17212b; background: #f5f7f9; }
.hero { display: flex; justify-content: space-between; align-items: center; gap: 24px; padding: 18px 32px; background: #102b32; color: #fff; }
.hero-main { max-width: 700px; }.eyebrow { color: #9bc4bd; font-size: 11px; letter-spacing: .16em; font-weight: 700; }.eyebrow-dot { display: inline-block; width: 7px; height: 7px; margin-right: 8px; border-radius: 50%; background: #e7aa5b; box-shadow: 0 0 0 4px rgba(231,170,91,.18); }.title-row { display: flex; align-items: center; gap: 16px; margin-top: 0; }.hero-date { margin: 5px 0 0; color: #a9c2c0; font-size: 13px; }.title-icon { display: grid; place-items: center; width: 46px; height: 46px; border: 1px solid rgba(255,255,255,.18); border-radius: 14px; color: #e7aa5b; font-size: 23px; } h1 { margin: 0; font: 700 31px/1.1 Georgia, 'Noto Serif SC', serif; letter-spacing: -.03em; }.title-row p { margin: 7px 0 0; color: #a9c2c0; font-size: 13px; }.hero-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }.hero :deep(.el-button) { border-radius: 9px; }.ghost-button { border-color: rgba(255,255,255,.22); background: transparent; color: #e5efed; }.ghost-button:hover { border-color: #e7aa5b; color: #fff; background: rgba(255,255,255,.08); }.submit-button { border-color: #e7aa5b; background: #e7aa5b; color: #1a2a2b; font-weight: 700; }.submit-button span { margin-left: 10px; opacity: .6; font-size: 11px; }
.workspace { width: min(1180px, calc(100% - 40px)); margin: 24px auto 52px; }.progress-panel { display: flex; align-items: center; gap: 25px; margin-bottom: 18px; padding: 18px 22px; border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; box-shadow: 0 7px 24px rgba(22,52,60,.04); }.progress-copy { min-width: 210px; }.progress-title { display: flex; align-items: baseline; justify-content: space-between; gap: 15px; font-weight: 600; font-size: 13px; }.progress-title strong { color: #1c776e; font-size: 18px; }.progress-title em { color: #8b989b; font-style: normal; font-size: 13px; font-weight: 500; }.progress-caption { margin-top: 5px; color: #8b989b; font-size: 12px; }.progress-track { flex: 1; height: 9px; overflow: hidden; border-radius: 10px; background: #e8efee; }.progress-track span { display: block; height: 100%; border-radius: inherit; background: linear-gradient(90deg, #2d8e82, #e7aa5b); transition: width .35s ease; }.progress-percent { color: #1c776e; font-size: 24px; font-weight: 800; }.progress-percent small { font-size: 13px; }.stat-chip { display: flex; align-items: center; gap: 6px; padding-left: 20px; border-left: 1px solid #e5ebeb; color: #9b5a45; font-size: 12px; white-space: nowrap; }.stat-chip b { font-size: 17px; }.submitted-alert { margin-bottom: 18px; border-radius: 12px; }
.category-bar { display: flex; align-items: center; gap: 14px; margin-bottom: 8px; padding: 4px 12px 4px 14px; border: 1px solid #dfe7e8; border-radius: 10px; background: #eaf0f0; }.category-label { flex: none; color: #58706f; font-size: 12px; font-weight: 700; }.group-tabs { display: flex; flex: 1; gap: 8px; margin-bottom: 0; padding: 0; overflow-x: auto; border: 0; border-radius: 0; background: transparent; }.group-tab { display: flex; align-items: center; gap: 9px; min-width: 150px; padding: 10px 14px; border: 1px solid transparent; border-radius: 8px; background: transparent; color: #637778; cursor: pointer; font: 600 13px/1.2 inherit; white-space: nowrap; }.group-tab:hover { color: #1c776e; background: #fff; }.group-tab.active { border-color: #d5e5e2; background: #fff; color: #1c776e; box-shadow: 0 3px 10px rgba(22,52,60,.08); }.tab-index { color: #a0afaf; font-size: 10px; letter-spacing: .08em; }.group-tab b { margin-left: auto; color: #94a2a3; font-size: 11px; font-weight: 500; }.split-checker { display: grid; grid-template-columns: 250px minmax(0, 1fr) 220px; gap: 12px; margin-bottom: 18px; min-height: 470px; }.summary-panel { border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; box-shadow: 0 7px 24px rgba(22,52,60,.04); overflow: hidden; }.summary-heading { display: flex; justify-content: space-between; padding: 18px; border-bottom: 1px solid #edf1f1; color: #172b31; font-size: 16px; font-weight: 700; }.summary-icon { color: #2d8e82; }.summary-stat { display: flex; justify-content: space-between; align-items: center; padding: 16px 18px; border-bottom: 1px solid #edf1f1; color: #617678; font-size: 13px; }.summary-stat b { font-size: 20px; }.summary-stat.success b { color: #238172; }.summary-stat.pending b { color: #42575a; }.summary-stat.warning b, .warning-text { color: #bd663f; }.summary-divider { height: 1px; margin: 10px 18px 16px; background: #edf1f1; }.summary-progress-title { display: flex; justify-content: space-between; padding: 0 18px 9px; color: #4d6467; font-size: 12px; }.summary-progress-title b { color: #238172; font-size: 16px; }.summary-progress { height: 8px; margin: 0 18px; overflow: hidden; border-radius: 8px; background: #e7efed; }.summary-progress span { display: block; height: 100%; border-radius: inherit; background: #2d8e82; transition: width .3s ease; }.summary-context { display: grid; grid-template-columns: 1fr auto; gap: 0; margin: 22px 18px 0; border-top: 1px solid #edf1f1; }.summary-context span, .summary-context b { padding: 10px 0; border-bottom: 1px solid #edf1f1; font-size: 12px; }.summary-context span { color: #718183; }.summary-context b { color: #283f42; text-align: right; }.item-list { border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; box-shadow: 0 7px 24px rgba(22,52,60,.04); }.item-list { overflow: hidden; }.group-card { margin-bottom: 18px; padding: 0 26px; border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; box-shadow: 0 7px 24px rgba(22,52,60,.04); }.group-heading { display: flex; align-items: center; justify-content: space-between; min-height: 77px; border-bottom: 1px solid #edf1f1; }.group-kicker { color: #77928f; font-size: 10px; letter-spacing: .12em; text-transform: uppercase; }.group-heading h2 { margin: 5px 0 0; color: #172b31; font: 700 19px/1.2 Georgia, 'Noto Serif SC', serif; }.group-count { color: #829194; font-size: 12px; }.inspection-item { display: grid; grid-template-columns: minmax(220px, 1fr) minmax(570px, 1.65fr); gap: 26px; align-items: center; padding: 19px 0; border-bottom: 1px solid #edf1f1; }.inspection-item:last-child { border-bottom: none; }.item-title { display: flex; align-items: center; gap: 9px; color: #20343a; font-size: 14px; font-weight: 700; }.item-dot { width: 7px; height: 7px; border-radius: 50%; background: #bfd1ce; }.item-points { margin: 8px 0 0 16px; color: #879698; font-size: 12px; line-height: 1.5; }.item-controls { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }.result-picker :deep(.el-radio-button__inner) { display: flex; align-items: center; gap: 5px; min-width: 80px; padding: 9px 11px; border-color: #dbe6e5; color: #58706f; box-shadow: none; }.result-picker :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) { border-color: #2d8e82; background: #2d8e82; box-shadow: -1px 0 0 0 #2d8e82; color: #fff; }.result-picker :deep(.el-radio-button:nth-child(2) .el-radio-button__original-radio:checked + .el-radio-button__inner) { border-color: #c97856; background: #c97856; box-shadow: -1px 0 0 0 #c97856; }.result-picker :deep(.el-radio-button:nth-child(3) .el-radio-button__original-radio:checked + .el-radio-button__inner) { border-color: #8b9da0; background: #8b9da0; box-shadow: -1px 0 0 0 #8b9da0; }.measure-input { width: 180px; }.abnormal-input { flex: 1; min-width: 230px; }.has-abnormal { margin: 0 -10px; padding-right: 10px; padding-left: 10px; border-left: 3px solid #c97856; background: #fffaf8; }
.attach-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; flex-basis: 100%; }.attach-thumbs { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }.attach-thumb { position: relative; }.thumb-img { width: 42px; height: 42px; border-radius: 6px; border: 1px solid #dbe6e5; display: block; }.thumb-loading { display: grid; place-items: center; color: #9aa8aa; background: #f2f6f6; font-size: 12px; }.thumb-remove { position: absolute; top: -6px; right: -6px; width: 16px; height: 16px; border-radius: 50%; background: #c97856; color: #fff; font-size: 12px; line-height: 16px; text-align: center; cursor: pointer; }.attach-tip { color: #9aa8aa; font-size: 11px; }
.inspection-table { margin-bottom: 24px; }.read-only-card { padding-bottom: 2px; }.read-only-card :deep(.el-table th.el-table__cell) { color: #6d7e80; background: #f7f9f9; font-size: 12px; }.remark-card { margin-bottom: 18px; padding: 20px 24px; border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; }.remark-card > span, .remark-label span { color: #4d6467; font-size: 12px; font-weight: 700; letter-spacing: .04em; }.remark-card p { margin: 10px 0 0; color: #374b4f; line-height: 1.6; }.edit-remark-card :deep(.el-textarea) { margin-top: 10px; }.remark-label { display: flex; align-items: center; gap: 8px; }.remark-label small { color: #a2adae; font-size: 11px; }.mobile-actions { display: none; margin-top: 14px; }
@media (max-width: 900px) { .hero { align-items: flex-start; flex-direction: column; padding: 28px 20px; }.hero-actions { justify-content: flex-start; }.workspace { width: calc(100% - 28px); margin-top: 14px; }.progress-panel { align-items: stretch; flex-wrap: wrap; gap: 12px; }.progress-copy { width: 100%; }.progress-track { order: 3; flex-basis: 100%; }.stat-chip { margin-left: auto; padding-left: 0; border-left: 0; }.category-bar { display: flex; align-items: center; gap: 14px; margin-bottom: 8px; padding: 4px 12px 4px 14px; border: 1px solid #dfe7e8; border-radius: 10px; background: #eaf0f0; }.category-label { flex: none; color: #58706f; font-size: 12px; font-weight: 700; }.group-tabs { display: flex; flex: 1; gap: 8px; margin-bottom: 0; padding: 0; overflow-x: auto; border: 0; border-radius: 0; background: transparent; }.group-tab { display: flex; align-items: center; gap: 9px; min-width: 150px; padding: 10px 14px; border: 1px solid transparent; border-radius: 8px; background: transparent; color: #637778; cursor: pointer; font: 600 13px/1.2 inherit; white-space: nowrap; }.group-tab:hover { color: #1c776e; background: #fff; }.group-tab.active { border-color: #d5e5e2; background: #fff; color: #1c776e; box-shadow: 0 3px 10px rgba(22,52,60,.08); }.tab-index { color: #a0afaf; font-size: 10px; letter-spacing: .08em; }.group-tab b { margin-left: auto; color: #94a2a3; font-size: 11px; font-weight: 500; }.split-checker { display: grid; grid-template-columns: 250px minmax(0, 1fr) 220px; gap: 12px; margin-bottom: 18px; min-height: 470px; }.summary-panel { border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; box-shadow: 0 7px 24px rgba(22,52,60,.04); overflow: hidden; }.summary-heading { display: flex; justify-content: space-between; padding: 18px; border-bottom: 1px solid #edf1f1; color: #172b31; font-size: 16px; font-weight: 700; }.summary-icon { color: #2d8e82; }.summary-stat { display: flex; justify-content: space-between; align-items: center; padding: 16px 18px; border-bottom: 1px solid #edf1f1; color: #617678; font-size: 13px; }.summary-stat b { font-size: 20px; }.summary-stat.success b { color: #238172; }.summary-stat.pending b { color: #42575a; }.summary-stat.warning b, .warning-text { color: #bd663f; }.summary-divider { height: 1px; margin: 10px 18px 16px; background: #edf1f1; }.summary-progress-title { display: flex; justify-content: space-between; padding: 0 18px 9px; color: #4d6467; font-size: 12px; }.summary-progress-title b { color: #238172; font-size: 16px; }.summary-progress { height: 8px; margin: 0 18px; overflow: hidden; border-radius: 8px; background: #e7efed; }.summary-progress span { display: block; height: 100%; border-radius: inherit; background: #2d8e82; transition: width .3s ease; }.summary-context { display: grid; grid-template-columns: 1fr auto; gap: 0; margin: 22px 18px 0; border-top: 1px solid #edf1f1; }.summary-context span, .summary-context b { padding: 10px 0; border-bottom: 1px solid #edf1f1; font-size: 12px; }.summary-context span { color: #718183; }.summary-context b { color: #283f42; text-align: right; }.item-list { border: 1px solid #dfe7e8; border-radius: 14px; background: #fff; box-shadow: 0 7px 24px rgba(22,52,60,.04); }.item-list { overflow: hidden; }.group-card { padding: 0 16px; }.inspection-item { display: block; padding: 17px 0; }.item-controls { margin-top: 14px; }.measure-input { width: 170px; } }
@media (max-width: 560px) { h1 { font-size: 27px; }.hero-actions :deep(.el-button) { flex: 1; }.item-controls { display: block; }.result-picker { display: flex; width: 100%; }.result-picker :deep(.el-radio-button) { flex: 1; }.result-picker :deep(.el-radio-button__inner) { justify-content: center; width: 100%; min-width: 0; padding: 9px 5px; }.measure-input, .abnormal-input { width: 100%; margin-top: 10px; }.mobile-actions { display: flex; justify-content: flex-end; }.mobile-actions .el-button { flex: 1; }.group-heading { min-height: 68px; }.group-heading h2 { font-size: 17px; } }
@media (prefers-reduced-motion: reduce) { .progress-track span { transition: none; } }
@media (max-width: 900px) { .split-checker { grid-template-columns: 220px minmax(0, 1fr); } .summary-panel { grid-column: 1 / -1; display: grid; grid-template-columns: repeat(3, 1fr); } .summary-heading, .summary-divider, .summary-progress-title, .summary-progress, .summary-context { grid-column: 1 / -1; } .summary-stat { border-bottom: 0; } .detail-panel { padding: 0 18px 18px; } } @media (max-width: 680px) { .split-checker { display: block; min-height: 0; } .summary-panel { display: block; margin-top: 12px; } .item-list { margin-bottom: 12px; max-height: 280px; overflow-y: auto; } .detail-heading { min-height: 68px; } .detail-heading h2 { font-size: 17px; } .detail-nav { padding-bottom: 10px; } .detail-field .result-picker { display: flex; width: 100%; } .detail-field .result-picker :deep(.el-radio-button) { flex: 1; } .detail-field .result-picker :deep(.el-radio-button__inner) { width: 100%; min-width: 0; justify-content: center; padding: 9px 5px; } }/* 紧凑桌面布局：工作区与顶部标题内容保持同宽 */ .workspace { width: 100%; max-width: none; box-sizing: border-box; padding: 18px 10px 40px; margin: 0; } .progress-panel { margin-bottom: 10px; padding: 14px 18px; } .group-tabs { margin-bottom: 8px; padding: 4px; } .group-tab { padding: 8px 12px; } .split-checker { grid-template-columns: 250px minmax(0, 1fr) 220px; gap: 8px; margin-bottom: 12px; } .item-list, .detail-panel, .summary-panel { border-radius: 9px; } .list-heading, .detail-heading { min-height: 64px; } .list-heading { padding: 0 14px 12px; } .list-item { padding-top: 10px; padding-bottom: 10px; } .detail-panel { padding: 0 16px 16px; } .detail-table-title { margin-top: 12px; } .check-table-row { min-height: 78px; padding: 8px 10px; } .photo-section { margin-top: 12px; padding-top: 12px; } .summary-heading { padding: 14px; } .summary-stat { padding: 12px 14px; }@media (max-width: 900px) { .workspace { width: 100%; padding: 14px 10px 32px; margin: 0; } .split-checker { grid-template-columns: 220px minmax(0, 1fr); } .summary-panel { grid-column: 1 / -1; } } @media (max-width: 680px) { .split-checker { display: block; } .summary-panel { display: block; } }
.split-checker { grid-template-columns: clamp(178px, 16%, 250px) minmax(0, 1fr) clamp(210px, 23%, 330px); min-height: 0; }
.item-list { align-self: start; }
.entry-panel { container-type: inline-size; min-width: 0; background: white; border: 1px solid #dfe7e8; border-radius: 9px; }
.panel-bar, .subgroup-choice {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 14px;
  color: #597175;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.panel-bar h2 { margin: 0; font-size: 16px; color: #172b31; }
.subgroup-choice {
  width: 100%;
  border: 0;
  border-top: 1px solid #e6eded;
  background: white;
  cursor: pointer;
  font-family: inherit;
  text-align: left;
}
.subgroup-choice b { font-size: 14px; }
.subgroup-choice span { white-space: nowrap; }
.subgroup-choice:hover { background: #f4f9f8; }
.subgroup-choice[aria-pressed="true"] { color: #086d61; background: #e7f5f2; box-shadow: inset 3px 0 #198575; }
.subgroup-choice:focus-visible { outline: 2px solid #198575; outline-offset: -3px; }
.entry-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) 240px minmax(140px, 1fr);
  align-items: center;
  gap: 10px 14px;
  padding: 10px 14px;
  border-top: 1px solid #e1eaec;
}
.column-titles { background: #f3f7f9; color: #476064; font-size: 13px; font-weight: 600; }
.check-copy { font-size: 14px; overflow-wrap: anywhere; }
.check-copy small { display: block; margin-top: 3px; font-size: 12px; line-height: 1.5; color: #5d7078; }
.check-entry.exception { background: #fff9f1; box-shadow: inset 3px 0 #cd7929; }
.check-entry .result-picker { display: flex; flex-wrap: nowrap; width: 100%; }
.check-entry .result-picker :deep(.el-radio-button) { flex: 1; }
.check-entry .result-picker :deep(.el-radio-button__inner) { width: 100%; min-width: 0; justify-content: center; padding: 9px 4px; font-size: 13px; }
.exception-info { grid-column: 1 / -1; display: grid; gap: 8px; }
.exception-info .thumb-remove { border: 0; padding: 0; }
@container (max-width: 620px) {
  .column-titles { display: none; }
  .check-entry { grid-template-columns: 228px minmax(0, 1fr); }
  .check-copy { grid-column: 1 / -1; }
}
@container (max-width: 410px) {
  .check-entry { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 900px) {
  .split-checker { grid-template-columns: 180px minmax(0, 1fr); }
}
@media (max-width: 680px) {
  .item-list { display: flex; overflow-x: auto; }
  .item-list .panel-bar { display: none; }
  .subgroup-choice { flex: none; width: auto; white-space: nowrap; }
}
/* 已提交只读列表：分组卡片两列排布，窄屏回落单列 */
.submitted-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 18px; align-items: start; }
.submitted-grid .group-card { padding: 0 18px; }
.submitted-grid .group-heading { min-height: 68px; }
@media (max-width: 1100px) { .submitted-grid { grid-template-columns: minmax(0, 1fr); } }
</style>

