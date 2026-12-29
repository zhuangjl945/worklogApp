<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  ticketAccept,
  ticketAssign,
  ticketClose,
  ticketDetail,
  ticketDone,
  ticketReject,
  ticketReply
} from '../../api/ticket'
import { userRoster } from '../../api/user'
import { fetchTicketImage } from '../../utils/ticketThumb'
import { tryDeleteOssObject, uploadToOss } from '../../utils/oss'
import { can } from '../../utils/auth'
import './mobile.css'

/**
 * 运维手机处理页（钉钉推送链接落地页）。
 *
 * 与报修人进度页（MobileTicketDetailView）是两套视角：
 * 这里走管理端接口（登录 + ticket.manage + 同科室校验），能看到电话、内部备注，
 * 能受理 / 派单 / 回复 / 完成 / 退回 / 归档。样式复用 mobile.css，不引 Element Plus。
 */

const route = useRoute()
const id = String(route.params.id || '')

const loading = ref(true)
const busy = ref(false)
const errorMsg = ref('')
const notice = ref('')
const data = ref(null)

const replyText = ref('')
const replyVisible = ref(true)
const replyShots = ref([])
const doneRemark = ref('')

// 派单 / 退回用页内面板，不用浏览器 prompt：手机钉钉 webview 里 prompt 体验不可控
const assignOpen = ref(false)
const assignUser = ref('')
const assignRemark = ref('')
const deptUsers = ref([])
const rejectOpen = ref(false)
const rejectReason = ref('')
const closeConfirm = ref(false)

// 轻提示：3 秒自动消失，避免常驻遮挡操作区
let noticeTimer = null
function toast(text) {
  notice.value = text
  if (noticeTimer) clearTimeout(noticeTimer)
  noticeTimer = setTimeout(() => { notice.value = '' }, 3000)
}

const status = computed(() => data.value?.status ?? -1)
const canAccept = computed(() => status.value === 0)
const canAssign = computed(() => status.value === 0 || status.value === 10)
const canWork = computed(() => status.value === 10)
const canClose = computed(() => status.value === 30 || status.value === 50)
const canReply = computed(() => status.value !== 30 && status.value !== 40)
const canManage = computed(() => can('ticket.manage', ['USER']))

const statusCardClass = computed(() => {
  if (status.value === 30 || status.value === 40) return 'm-card m-card--status-done'
  if (status.value === 10 || status.value === 20) return 'm-card m-card--status-active'
  return 'm-card m-card--status-pending'
})

const statusClass = computed(() => {
  if (status.value === 30 || status.value === 40) return 'm-status s-done'
  if (status.value === 50) return 'm-status'
  return 'm-status s-wait'
})

const slaOverdue = computed(() =>
  status.value === 0 && data.value?.slaRemainMinutes != null && data.value.slaRemainMinutes < 0)

const slaText = computed(() => {
  const m = data.value?.slaRemainMinutes
  if (m == null) return ''
  if (status.value === 0) {
    return m < 0 ? `已超时未受理 ${spanText(-m)}` : `剩余 ${spanText(m)} 需受理`
  }
  return m < 0 ? `超时受理（晚 ${spanText(-m)}）` : '已按时受理'
})

const autoConfirmText = computed(() => {
  const m = data.value?.autoConfirmRemainMinutes
  if (status.value !== 20 || m == null) return ''
  return m <= 0 ? '报修人已超时未确认，系统即将自动确认'
    : `报修人未确认，${spanText(m)}后系统将自动确认已解决`
})

function spanText(minutes) {
  if (minutes < 60) return `${minutes} 分钟`
  const h = Math.floor(minutes / 60)
  const mm = minutes % 60
  return mm ? `${h} 小时 ${mm} 分` : `${h} 小时`
}

/* 附图：objectKey 经后端代理换成可渲染地址（登录态 + 同科室校验在后端） */
const urlMap = ref({})
const allImageKeys = computed(() => {
  const out = []
  for (const k of data.value?.images || []) out.push(k)
  for (const l of data.value?.logs || []) {
    for (const k of l.images || []) out.push(k)
  }
  return out
})
watch(allImageKeys, async (keys) => {
  await Promise.all(keys.map(async (k) => {
    if (!k || urlMap.value[k]) return
    const url = await fetchTicketImage(id, k)
    if (url) urlMap.value[k] = url
  }))
}, { immediate: true })

function shotSrc(key) {
  return urlMap.value[key] || ''
}

// 点图放大：全屏浮层，再点关闭
const previewUrl = ref('')

onMounted(load)

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    const resp = await ticketDetail(id)
    data.value = resp.data
  } catch (e) {
    errorMsg.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function act(fn, okMessage) {
  busy.value = true
  try {
    await fn()
    toast(okMessage)
    await load()
  } catch (e) {
    toast(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

function onAccept() {
  act(() => ticketAccept(id), '已受理，并生成对应工作记录')
}

async function openAssign() {
  assignOpen.value = true
  assignUser.value = ''
  assignRemark.value = ''
  if (!deptUsers.value.length && data.value?.deptId) {
    try {
      const resp = await userRoster({ size: 200, deptId: data.value.deptId })
      deptUsers.value = resp.data || []
    } catch {
      toast('同事列表加载失败，可直接联系科室管理员')
    }
  }
}

function onAssign() {
  if (!assignUser.value) {
    toast('请选择接收人')
    return
  }
  act(async () => {
    await ticketAssign(id, { toUserId: Number(assignUser.value), remark: assignRemark.value || undefined })
    assignOpen.value = false
  }, '已派单')
}

async function onPickShots(event) {
  const files = Array.from(event.target?.files || [])
  event.target.value = ''
  const dir = `tickets/${data.value?.channelCode || ''}/`
  for (const file of files) {
    if (replyShots.value.length >= 9) break
    const item = { key: '', preview: URL.createObjectURL(file), name: file.name }
    replyShots.value.push(item)
    try {
      item.key = await uploadToOss(file, dir)
    } catch (e) {
      toast(e?.message || '上传失败')
      const idx = replyShots.value.indexOf(item)
      if (idx >= 0) {
        URL.revokeObjectURL(item.preview)
        replyShots.value.splice(idx, 1)
      }
    }
  }
}

function removeShot(i) {
  const item = replyShots.value[i]
  if (item?.preview) URL.revokeObjectURL(item.preview)
  if (item?.key) tryDeleteOssObject(item.key)
  replyShots.value.splice(i, 1)
}

function onReply() {
  const text = replyText.value.trim()
  const keys = replyShots.value.map((s) => s.key).filter(Boolean)
  if (!text && !keys.length) {
    toast('请填写回复内容')
    return
  }
  act(async () => {
    await ticketReply(id, {
      remark: text || '（仅附图）',
      imageKeys: keys,
      visibleToReporter: replyVisible.value
    })
    replyText.value = ''
    replyShots.value = []
    replyVisible.value = true
  }, replyVisible.value ? '已回复报修人' : '已保存内部备注')
}

function onDone() {
  act(async () => {
    await ticketDone(id, doneRemark.value || undefined)
    doneRemark.value = ''
  }, '已标记完成，等待报修人确认')
}

function onReject() {
  const reason = rejectReason.value.trim()
  if (reason.length < 4) {
    toast('退回理由至少填写 4 个字')
    return
  }
  act(async () => {
    await ticketReject(id, reason)
    rejectOpen.value = false
    rejectReason.value = ''
  }, '已退回')
}

function onClose() {
  act(async () => {
    await ticketClose(id)
    closeConfirm.value = false
  }, '已归档')
}
</script>

<template>
  <div class="m-shell">
    <header class="m-topbar">
      <h1>问题处理</h1>
      <span v-if="data" class="m-sub">{{ data.ticketNo }}</span>
    </header>

    <main class="m-body">
      <div v-if="notice" class="m-note handle-toast">{{ notice }}</div>

      <div v-if="loading" class="m-center"><p>加载中…</p></div>
      <div v-else-if="errorMsg" class="m-error">{{ errorMsg }}</div>

      <template v-else-if="data">
        <!-- 问题概览 -->
        <section :class="statusCardClass">
          <div class="handle-head">
            <span :class="statusClass">{{ data.statusName }}</span>
            <span v-if="data.urgencyName" class="handle-urgency" :class="{ hot: data.urgency <= 2 }">{{ data.urgencyName }}</span>
          </div>
          <div class="m-ticket-no">{{ data.ticketNo }}</div>
          <h2 class="m-ticket-title">{{ data.title }}</h2>
          <p v-if="data.content" class="handle-content">{{ data.content }}</p>
          <div v-if="slaText" class="handle-sla" :class="{ ov: slaOverdue }">{{ slaText }}</div>
          <div v-if="autoConfirmText" class="handle-sla">{{ autoConfirmText }}</div>

          <div v-if="data.images?.length" class="m-thumbs">
            <img v-for="(k, i) in data.images" :key="i" :src="shotSrc(k)" alt="现场照片"
                 loading="lazy" @click="previewUrl = shotSrc(k)">
          </div>

          <dl class="m-kv">
            <dt>报修人</dt><dd>{{ data.contactName || '匿名' }}</dd>
            <dt>联系电话</dt>
            <dd>
              <a v-if="data.contactPhone" :href="'tel:' + data.contactPhone" class="handle-tel">{{ data.contactPhone }}</a>
              <template v-else>—</template>
            </dd>
            <dt>发生地点</dt><dd>{{ data.location || '—' }}</dd>
            <dt>问题科室</dt><dd>{{ data.bizDeptName || '—' }}</dd>
            <dt>问题类型</dt><dd>{{ data.categoryName || '未指定' }}</dd>
            <dt>处理人</dt><dd>{{ data.assigneeName || '尚未受理' }}</dd>
            <dt>提交时间</dt><dd>{{ data.createTime }}</dd>
            <dt v-if="data.acceptTime">受理时间</dt><dd v-if="data.acceptTime">{{ data.acceptTime }}</dd>
          </dl>
        </section>

        <!-- 处理动作 -->
        <section v-if="canManage" class="m-card">
          <h3 class="handle-sec">处理动作</h3>

          <div class="handle-actions">
            <button v-if="canAccept" class="m-btn" :disabled="busy" @click="onAccept">受理并生成工作记录</button>
            <button v-if="canAssign" class="m-btn ghost" :disabled="busy" @click="openAssign">派单给同事</button>
            <button v-if="canWork || canAssign" class="m-btn danger" :disabled="busy" @click="rejectOpen = !rejectOpen">退回</button>
            <button v-if="canClose" class="m-btn ghost" :disabled="busy" @click="closeConfirm = true">归档</button>
          </div>

          <!-- 派单面板 -->
          <div v-if="assignOpen" class="handle-panel">
            <label class="m-label">接收人</label>
            <select v-model="assignUser" class="m-input">
              <option value="" disabled>请选择本科室同事</option>
              <option v-for="u in deptUsers" :key="u.id" :value="u.id">{{ u.realName }}（{{ u.username }}）</option>
            </select>
            <input v-model="assignRemark" class="m-input" maxlength="200" placeholder="派单说明（可选）">
            <div class="m-inline-actions">
              <button class="m-btn" :disabled="busy" @click="onAssign">确认派单</button>
              <button class="m-btn ghost" :disabled="busy" @click="assignOpen = false">取消</button>
            </div>
          </div>

          <!-- 退回面板 -->
          <div v-if="rejectOpen" class="handle-panel">
            <label class="m-label">退回理由（报修人可见，至少 4 个字）</label>
            <textarea v-model="rejectReason" class="m-textarea" rows="3" maxlength="500"
                      placeholder="例如：非本科室职责，请联系总务处"></textarea>
            <div class="m-inline-actions">
              <button class="m-btn danger" :disabled="busy" @click="onReject">确认退回</button>
              <button class="m-btn ghost" :disabled="busy" @click="rejectOpen = false">取消</button>
            </div>
          </div>

          <!-- 归档二次确认 -->
          <div v-if="closeConfirm" class="handle-panel">
            <p class="m-hint">归档后工单不可再变更，确认归档？</p>
            <div class="m-inline-actions">
              <button class="m-btn danger" :disabled="busy" @click="onClose">确认归档</button>
              <button class="m-btn ghost" :disabled="busy" @click="closeConfirm = false">取消</button>
            </div>
          </div>

          <!-- 完成 -->
          <div v-if="canWork" class="handle-panel">
            <input v-model="doneRemark" class="m-input" maxlength="200" placeholder="完成说明（报修人可见，可选）">
            <button class="m-btn" :disabled="busy" @click="onDone">标记完成，等报修人确认</button>
          </div>

          <p v-if="data.workRecordId" class="m-hint">已生成工作记录 #{{ data.workRecordId }}，可到管理端「工作记录」查看。</p>
        </section>

        <!-- 回复与备注 -->
        <section v-if="canManage && canReply" class="m-card">
          <h3 class="handle-sec">回复与备注</h3>
          <textarea v-model="replyText" class="m-textarea" rows="3" maxlength="5000"
                    placeholder="写点处理进展，报修人在手机上能看到"></textarea>
          <div v-if="replyShots.length" class="m-shots">
            <div v-for="(s, i) in replyShots" :key="i" class="m-shot">
              <img :src="s.preview" alt="回复附图">
              <button class="m-shot-del" type="button" @click="removeShot(i)">×</button>
            </div>
          </div>
          <div class="handle-reply-tools">
            <label class="handle-up">
              ＋ 附图
              <input type="file" accept="image/*" multiple hidden @change="onPickShots">
            </label>
            <label class="handle-visible">
              <input v-model="replyVisible" type="checkbox"> 对报修人可见
            </label>
            <button class="m-btn handle-send" :disabled="busy" @click="onReply">发送</button>
          </div>
        </section>

        <!-- 处理记录 -->
        <section class="m-card">
          <h3 class="handle-sec">处理记录</h3>
          <ul class="m-flow">
            <li v-for="(l, i) in data.logs" :key="l.id" :class="{ now: i === 0 }">
              <div class="m-flow-h">
                <b>{{ l.operatorName || '系统' }}</b>
                <span>{{ l.action }}</span>
                <em v-if="l.visibleToReporter === 0" class="handle-internal">仅内部可见</em>
              </div>
              <div class="m-flow-t">{{ l.createTime }}</div>
              <p v-if="l.remark">{{ l.remark }}</p>
              <div v-if="l.images?.length" class="m-thumbs">
                <img v-for="(k, j) in l.images" :key="j" :src="shotSrc(k)" alt="处理附图"
                     loading="lazy" @click="previewUrl = shotSrc(k)">
              </div>
            </li>
          </ul>
        </section>
      </template>
    </main>

    <!-- 图片放大浮层 -->
    <div v-if="previewUrl" class="handle-preview" @click="previewUrl = ''">
      <img :src="previewUrl" alt="查看大图">
    </div>
  </div>
</template>

<style scoped>
.handle-toast {
  position: sticky;
  top: 64px;
  z-index: 20;
}

.handle-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.handle-urgency {
  font-size: 13px;
  padding: 2px 10px;
  border-radius: 999px;
  background: var(--line-light);
  color: var(--ink-soft);
}

.handle-urgency.hot {
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}

.handle-content {
  margin: 8px 0 0;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--ink-soft);
}

.handle-sla {
  margin-top: 10px;
  font-size: 14px;
  color: var(--warn);
  background: var(--warn-soft);
  border-radius: var(--radius-sm);
  padding: 8px 10px;
}

.handle-sla.ov {
  color: var(--accent);
  background: var(--accent-soft);
  font-weight: 600;
}

.handle-tel {
  color: var(--accent);
  text-decoration: none;
  font-weight: 600;
}

.handle-sec {
  margin: 0 0 12px;
  font-size: 16px;
  font-weight: 700;
}

.handle-actions {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.handle-panel {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px dashed var(--line);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.handle-panel .m-btn {
  width: 100%;
}

.handle-panel .m-inline-actions .m-btn {
  width: auto;
  flex: 1;
}

.handle-reply-tools {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
  flex-wrap: wrap;
}

.handle-up {
  font-size: 14px;
  color: var(--accent);
  padding: 10px 4px;
  cursor: pointer;
}

.handle-visible {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  color: var(--ink-soft);
}

.handle-visible input {
  width: 18px;
  height: 18px;
  accent-color: var(--accent);
}

.handle-send {
  margin-left: auto;
  width: auto;
  padding-left: 28px;
  padding-right: 28px;
}

.handle-internal {
  font-style: normal;
  font-size: 12px;
  color: var(--warn);
  background: var(--warn-soft);
  border-radius: 4px;
  padding: 1px 6px;
  margin-left: 6px;
}

.handle-preview {
  position: fixed;
  inset: 0;
  z-index: 100;
  background: rgba(0, 0, 0, .88);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
}

.handle-preview img {
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
}
</style>