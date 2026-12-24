<script setup>
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import {
  fetchFormToken,
  fetchTicketDetail,
  fetchMeta,
  submitTicket,
  tryDeleteTicketImage,
  uploadTicketImage
} from '../../api/ticketPublic'
import { compressImage } from '../../utils/imageCompress'
import { saveTicket } from '../../utils/ticketVault'
import {
  normalizePhone,
  prepareTicketDescription,
  randomQueryCode,
  resolveFormRules,
  submitBlockReason
} from '../../utils/ticketFormGuard'
import './mobile.css'

const route = useRoute()
const channelCode = String(route.params.channelCode || '').toUpperCase()
try { localStorage.setItem('last_ticket_channel', channelCode) } catch { /* 忽略存储限制 */ }

const DRAFT_KEY = `ticket_draft_${channelCode}`

const booting = ref(true)
const bootError = ref('')
const submitting = ref(false)
const errorMsg = ref('')

const formToken = ref('')
const meta = ref(null)

const form = reactive({
  content: '',
  location: '',
  contactName: '',
  contactPhone: '',
  categoryId: null,
  urgency: 3,  // 默认选普通级别，服务端 meta 返回的 urgencies 列表决定实际可选范围
  imageKeys: [],
  website: ''            // 蜜罐：页面上这个输入框对人是隐藏的，人不会填它
})

// 本地预览用（objectURL），与真正上传到 OSS 的 key 一一对应
const shots = ref([])
// 一次选多张时，上一张 finally 和下张 push 之间 uploading 会空一拍，用这个把整段选择包住
const filePickBusy = ref(false)

// 表单规则（哪些字段必填、最少几个字、照片至少几张）由服务端按「参数配置 → 登记表单」下发，
// 页面只负责照着渲染标记和自己先拦一道；真正的裁决仍在服务端，两边读的是同一份参数。
const rules = computed(() => resolveFormRules(meta.value?.formRules))
const maxImages = computed(() => meta.value?.maxImages ?? rules.value.maxImages)
// 服务端已把「渠道勾选 OR 全局参数」合并进 needPhone，这里再兜一层，防旧后端不下发参数
const needPhone = computed(() => !!meta.value?.needPhone || rules.value.contactPhoneRequired)
const description = computed(() => prepareTicketDescription(form.content, rules.value))
const minImages = computed(() => rules.value.minImages)
const categoryOptions = computed(() => meta.value?.categories || [])
const categoryRequired = computed(() => rules.value.categoryRequired && categoryOptions.value.length > 0)
const showOptional = ref(false)
const extraGroups = computed(() => {
  const required = needPhone.value || rules.value.contactNameRequired ||
    rules.value.locationRequired || categoryRequired.value
  return required ? [true, false] : [false]
})
const camera = ref(null)
const album = ref(null)
const result = ref(null)

onMounted(async () => {
  document.documentElement.classList.add('m-ticket-page')
  try {
    const tokenResp = await fetchFormToken(channelCode)
    formToken.value = tokenResp.data.formToken
    const metaResp = await fetchMeta(tokenResp.data.formToken)
    meta.value = metaResp.data
    restoreDraft()
  } catch (e) {
    bootError.value = e?.message || '登记入口无效，请重新扫码'
  } finally {
    booting.value = false
  }
})

onUnmounted(() => {
  document.documentElement.classList.remove('m-ticket-page')
  clearShots()
})

function restoreDraft() {
  try {
    const raw = sessionStorage.getItem(DRAFT_KEY)
    if (!raw) return
    const d = JSON.parse(raw)
    // 兼容旧版只填过标题的草稿，不回填查询密码和已失效的照片预览。
    if (!d.content && typeof d.title === 'string') d.content = d.title
    for (const key of ['content', 'location', 'contactName', 'contactPhone']) {
      if (typeof d[key] === 'string') form[key] = d[key]
    }
    if (categoryOptions.value.some(c => c.id === d.categoryId)) form.categoryId = d.categoryId
    if (d.urgency) form.urgency = d.urgency
    showOptional.value = !!(
      (form.contactName && !rules.value.contactNameRequired) || (form.contactPhone && !needPhone.value) ||
      (form.location && !rules.value.locationRequired) || (form.categoryId && !categoryRequired.value) ||
      form.urgency !== 3
    )
  } catch {
    /* 草稿坏了不影响填表 */
  }
}

function keepDraft() {
  errorMsg.value = ''
  try {
    const { content, location, contactName, contactPhone, categoryId, urgency } = form
    sessionStorage.setItem(DRAFT_KEY, JSON.stringify({
      content, location, contactName, contactPhone, categoryId, urgency
    }))
  } catch {
    /* 隐私模式下仍可继续填写 */
  }
}

function clearShots() {
  shots.value.forEach((s) => s.preview && URL.revokeObjectURL(s.preview))
  shots.value = []
  form.imageKeys = []
}

async function onPickFiles(event) {
  const files = Array.from(event.target?.files || [])
  event.target.value = ''            // 允许连续选同一张文件
  if (!files.length || filePickBusy.value || submitting.value) return
  errorMsg.value = ''
  filePickBusy.value = true
  try {
    for (const file of files) {
      if (shots.value.length >= maxImages.value) {
        errorMsg.value = `最多 ${maxImages.value} 张图片`
        break
      }
      const item = reactive({ key: null, preview: '', uploading: true })
      shots.value.push(item)
      try {
        const compressed = await compressImage(file)
        if (!shots.value.includes(item)) break
        item.preview = URL.createObjectURL(compressed)
        item.key = await uploadTicketImage(formToken.value, compressed)
        form.imageKeys.push(item.key)
      } catch (e) {
        errorMsg.value = e?.message || '图片上传失败'
        if (item.preview) URL.revokeObjectURL(item.preview)
        const idx = shots.value.indexOf(item)
        if (idx >= 0) shots.value.splice(idx, 1)
      } finally {
        item.uploading = false
      }
    }
  } finally {
    filePickBusy.value = false
  }
}

function removeShot(index) {
  const item = shots.value[index]
  if (!item || item.uploading || submitting.value) return
  if (item.preview) URL.revokeObjectURL(item.preview)
  if (item.key) {
    const at = form.imageKeys.indexOf(item.key)
    if (at >= 0) form.imageKeys.splice(at, 1)
    tryDeleteTicketImage(formToken.value, item.key)
  }
  shots.value.splice(index, 1)
}

function onPhoneInput() {
  form.contactPhone = normalizePhone(form.contactPhone).slice(0, 20)
  keepDraft()
}

async function showError(msg, field) {
  errorMsg.value = msg
  if (field === 'f-phone' && !needPhone.value) showOptional.value = true
  await nextTick()
  const el = document.getElementById(field)
  el?.scrollIntoView({ block: 'center' })
  el?.focus({ preventScroll: true })
}

async function onSubmit() {
  if (submitting.value || filePickBusy.value) return
  const { title, content, minLength } = description.value
  if (!content || content.length < minLength) {
    await showError(content ? `问题描述至少 ${minLength} 个字` : '请填写问题描述', 'f-content')
    return
  }
  const queryCode = randomQueryCode()
  const blocked = submitBlockReason({
    ...form, title, content, queryCode,
    categoryOptions: categoryOptions.value,
    imageCount: form.imageKeys.length,
    needPhone: needPhone.value,
    rules: rules.value
  })
  if (blocked) {
    if (blocked.field === 'f-title') {
      await showError('请在描述开头补充问题详情', 'f-content')
    } else {
      await showError(blocked.msg, blocked.field)
    }
    return
  }
  errorMsg.value = ''
  submitting.value = true
  keepDraft()
  try {
    const phone = normalizePhone(form.contactPhone)
    const resp = await submitTicket({
      formToken: formToken.value,
      title,
      content,
      location: form.location.trim() || undefined,
      contactName: form.contactName.trim() || undefined,
      contactPhone: phone || undefined,
      queryCode,
      categoryId: form.categoryId || undefined,
      urgency: form.urgency,
      imageKeys: form.imageKeys,
      website: form.website
    })
    // 后端同时下发 queryCode 与历史名 accessToken（值相同）：取前者，后者只用于旧缓存页面
    const { ticketNo, saved } = resp.data
    const code = resp.data.queryCode || resp.data.accessToken || queryCode
    try {
      sessionStorage.removeItem(DRAFT_KEY)
    } catch { /* ignore */ }
    clearShots()
    result.value = { ticketNo, queryCode: code, checking: saved !== false, temporary: false }
    window.scrollTo(0, 0)
    if (saved !== false) {
      // HttpOnly 凭证无法从脚本读取，用一次无密码访问确认浏览器已保存它。
      // 校验失败也不重提工单，只在当前标签页留一份临时凭证。
      fetchTicketDetail(ticketNo).catch(() => {
        if (result.value?.ticketNo !== ticketNo) return
        saveTicket(ticketNo, code, title || content.slice(0, 60))
        result.value.temporary = true
      }).finally(() => {
        if (result.value?.ticketNo === ticketNo) result.value.checking = false
      })
    }
  } catch (e) {
    const msg = e?.message || '提交失败'
    // 令牌 30 分钟过期（用户去接了个电话回来再提交）：自动换一张再试一次
    if (/过期|重新扫码/.test(msg) && !errorMsg.value) {
      errorMsg.value = '填表凭证已过期，正在重新获取，请再点一次提交'
      try {
        const resp = await fetchFormToken(channelCode)
        formToken.value = resp.data.formToken
        return
      } catch (inner) {
        errorMsg.value = inner?.message || msg
        return
      }
    }
    errorMsg.value = msg
  } finally {
    submitting.value = false
  }
}

/**
 * 分段按钮一行四档，每格只有 60 多 px，「约 24 小时内受理」会被拆成三行竖排。
 * 这里只留时长；完整说法在工单详情里再看。
 */
function formatSlaHint(minutes) {
  const m = Number(minutes)
  if (!Number.isFinite(m) || m <= 0) return ''
  if (m < 60) return `${m}分内`
  if (m < 1440) {
    const h = m / 60
    return `${Number.isInteger(h) ? h : h.toFixed(1)}小时内`
  }
  const d = m / 1440
  return `${Number.isInteger(d) ? d : d.toFixed(1)}天内`
}

function copy(text) {
  if (navigator.clipboard?.writeText) {
    navigator.clipboard.writeText(text).catch(() => {})
  }
}

async function again() {
  // 提交成功时服务端已作废这张 form token，再登记必须重新换一张
  try {
    const resp = await fetchFormToken(channelCode)
    formToken.value = resp.data.formToken
  } catch (e) {
    bootError.value = e?.message || '重新获取登记凭证失败，请刷新页面'
  }
  result.value = null
  errorMsg.value = ''
  showOptional.value = false
  form.content = ''
  form.location = ''
  form.contactName = ''
  form.contactPhone = ''
  form.categoryId = null
  form.urgency = 3
  form.website = ''
}
</script>

<template>
  <div class="m-shell" :class="{ 'has-error': errorMsg }">
    <header class="m-topbar">
      <h1>问题登记</h1>
      <span class="m-sub">{{ meta?.bizDeptName || meta?.channelName || '' }}</span>
      <RouterLink class="m-link" to="/m/query">查进度</RouterLink>
    </header>

    <main class="m-body">
      <div v-if="booting" class="m-center">
        <div class="m-center-ic">⏳</div>
        <div>正在打开登记入口…</div>
      </div>

      <div v-else-if="bootError" class="m-center">
        <div class="m-center-ic">⚠️</div>
        <div>{{ bootError }}</div>
        <p>请检查二维码是否过期或联系管理员。</p>
      </div>

      <!-- 提交成功：单号与查询密码只出现这一次 -->
      <template v-else-if="result">
        <div class="m-card m-card--status-done">
          <span class="m-status s-done">提交成功</span>
          <p class="m-ticket-no">{{ result.ticketNo }}</p>
          <div v-if="result.checking" class="m-note" role="status">正在确认此浏览器能否免密查看…</div>
          <div v-else-if="result.temporary" class="m-error" role="alert">
            工单已提交，暂未确认免密授权。请允许此网站使用 Cookie，并保存下方凭证，无需重复登记。
          </div>
          <div v-else class="m-note">
            在此浏览器打开“我的工单”即可查看进度。如需换设备或清除浏览器数据，请现在保存找回凭证。
          </div>
          <details :open="result.temporary">
            <summary>查看找回凭证</summary>
            <div class="m-secret">查询密码 <b>{{ result.queryCode }}</b></div>
            <button class="m-btn ghost" type="button" @click="copy(result.ticketNo + '\n' + result.queryCode)">
              复制单号和查询密码
            </button>
          </details>
          <div class="m-inline-actions" style="margin-top: 16px">
            <RouterLink class="m-btn" style="text-align:center;text-decoration:none" to="/m/query">我的工单</RouterLink>
            <RouterLink class="m-btn ghost" style="text-align:center;text-decoration:none"
                       :to="`/m/ticket/${result.ticketNo}`">
              查看进度
            </RouterLink>
          </div>
        </div>
        <button class="m-btn ghost" type="button" @click="again">再登记一个问题</button>
      </template>

      <template v-else>
        <fieldset class="registration" :disabled="submitting">
          <div class="m-card">
            <div class="m-field">
              <label class="m-label" for="f-content">
                <span id="description-label">问题描述</span>
                <span class="m-count">
                  <template v-if="description.minLength > 1 && description.content.length < description.minLength">
                    至少 {{ description.minLength }} 字
                  </template>
                  <template v-else>{{ form.content.length }}/5000</template>
                </span>
              </label>
              <div class="description-box">
                <textarea id="f-content" v-model="form.content" class="m-textarea" maxlength="5000"
                          required rows="4" aria-labelledby="description-label" aria-describedby="dictation-tip"
                          placeholder="问题描述……"
                          @input="keepDraft"></textarea>
                <label id="dictation-tip" for="f-content" class="dictation-tip">
                  <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
                    <rect x="9" y="2" width="6" height="13" rx="3"/>
                    <path d="M5 10v2a7 7 0 0 0 14 0v-2M12 19v3"/>
                  </svg>
                  语音输入请点键盘上的麦克风
                </label>
              </div>
            </div>

            <div id="shots" class="m-field" tabindex="-1">
              <div class="m-label">
                现场照片
                <span v-if="minImages > 0" class="m-req">至少 {{ minImages }} 张</span>
                <span v-else class="m-opt">选填</span>
                <span class="m-count">{{ shots.length }}/{{ maxImages }}</span>
              </div>
              <div v-if="shots.length" class="m-shots">
                <div v-for="(s, i) in shots" :key="i" class="m-shot">
                  <img v-if="s.preview" :src="s.preview" :alt="`现场照片 ${i + 1}`">
                  <div v-if="s.uploading" class="m-shot-state">上传中…</div>
                  <button v-else class="m-shot-del" type="button" :aria-label="`删除照片 ${i + 1}`"
                          @click="removeShot(i)">×</button>
                </div>
              </div>
              <div v-if="shots.length < maxImages" class="photo-actions">
                <input ref="camera" type="file" accept="image/*" capture="environment" hidden @change="onPickFiles">
                <input ref="album" type="file" accept="image/*" multiple hidden @change="onPickFiles">
                <button type="button" :disabled="filePickBusy" @click="camera.click()">
                  <svg width="21" height="21" viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M3 6h4l2-3h6l2 3h4a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1Z"/>
                    <circle cx="12" cy="13" r="4"/>
                  </svg>
                  拍照
                </button>
                <button type="button" :disabled="filePickBusy" @click="album.click()">
                  <svg width="21" height="21" viewBox="0 0 24 24" aria-hidden="true">
                    <rect x="3" y="3" width="18" height="18" rx="3"/>
                    <circle cx="9" cy="9" r="2"/>
                    <path d="m3 17 5-4 3 2 5-6 5 6"/>
                  </svg>
                  从相册选
                </button>
              </div>
            </div>
          </div>

          <!-- 渠道要求的字段始终可见，其余信息由用户自行展开。 -->
          <section v-for="required in extraGroups" :key="String(required)" class="m-card extra-card">
            <div v-if="required" class="m-label">还需填写 <span class="m-req">必填</span></div>
            <button v-else type="button" class="extra-toggle" :aria-expanded="showOptional"
                    aria-controls="optional-fields" @click="showOptional = !showOptional">
              补充信息 <span class="m-opt">选填</span>
              <span class="extra-action">{{ showOptional ? '收起' : '展开' }}</span>
            </button>
            <div v-show="required || showOptional" :id="required ? 'required-fields' : 'optional-fields'" class="extras">
              <div v-if="categoryOptions.length && required === categoryRequired" class="m-field">
                <label class="m-label" for="f-category">问题类型</label>
                <select id="f-category" v-model="form.categoryId" class="m-input" :required="required" @change="keepDraft">
                  <option :value="null" :disabled="required">{{ required ? '请选择问题类型' : '不指定' }}</option>
                  <option v-for="c in categoryOptions" :key="c.id" :value="c.id">{{ c.name }}</option>
                </select>
              </div>
              <div v-if="required === rules.locationRequired" class="m-field">
                <label class="m-label" for="f-loc">发生地点</label>
                <input id="f-loc" v-model="form.location" class="m-input" maxlength="200" :required="required"
                       placeholder="具体地点、设备名称" @input="keepDraft">
              </div>
              <div v-if="required === rules.contactNameRequired" class="m-field">
                <label class="m-label" for="f-name">姓名或工号</label>
                <input id="f-name" v-model="form.contactName" class="m-input" maxlength="50" :required="required"
                       placeholder="方便同事上门时确认" @input="keepDraft">
              </div>
              <div v-if="required === needPhone" class="m-field">
                <label class="m-label" for="f-phone">联系电话</label>
                <input id="f-phone" v-model="form.contactPhone" class="m-input" maxlength="20" inputmode="tel"
                       :required="required" placeholder="手机、短号或内线" @input="onPhoneInput">
              </div>
              <div v-if="!required && meta?.urgencies?.length" class="m-field">
                <span class="m-label">紧急程度</span>
                <div class="m-seg">
                  <button v-for="u in meta.urgencies" :key="u.code" type="button"
                          :aria-pressed="form.urgency === u.code" :class="{ on: form.urgency === u.code }"
                          @click="form.urgency = u.code; keepDraft()">
                    {{ u.name }}<small>{{ formatSlaHint(u.slaMinutes) }}</small>
                  </button>
                </div>
              </div>
            </div>
          </section>
        </fieldset>

        <!-- 蜜罐：对读屏软件和键盘都隐藏，只有按表单规律自动填字段的脚本会填它 -->
        <div class="m-field hp-fax" aria-hidden="true">
          <label for="f-fax">传真号码（请勿填写）</label>
          <input id="f-fax" class="m-input" v-model="form.website"
                 autocomplete="off" tabindex="-1" name="hp_fax_code" readonly
                 @focus="(e) => e.target.removeAttribute('readonly')">
        </div>

      </template>
    </main>

    <footer v-if="!booting && !bootError && !result" class="m-bar">
      <div class="submit-area">
        <div v-if="errorMsg" class="submit-error" role="alert">{{ errorMsg }}</div>
        <button class="m-btn" type="button" :disabled="submitting || filePickBusy" @click="onSubmit">
          {{ submitting ? '提交中…' : filePickBusy ? '照片上传中…' : '提交问题' }}
        </button>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.m-shell.has-error {
  padding-bottom: calc(128px + env(safe-area-inset-bottom));
}

.registration {
  min-width: 0;
  border: 0;
  padding: 0;
  margin: 0;
}

.registration .m-label {
  font-size: 16px;
}

.registration .m-count {
  margin-left: auto;
}

.registration .m-count,
.registration .m-opt,
.registration .m-textarea::placeholder,
.registration .m-input::placeholder {
  color: var(--ink-soft);
}

.registration svg {
  flex: none;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.description-box {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  overflow: hidden;
}

.description-box:focus-within {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px var(--accent-soft);
}

.description-box .m-textarea {
  display: block;
  border: none;
  box-shadow: none;
  resize: none;
  padding: 12px;
}

.dictation-tip {
  display: flex;
  align-items: center;
  gap: 7px;
  min-height: 44px;
  padding: 0 10px;
  color: var(--accent-deep);
  background: var(--accent-soft);
  font-size: 13px;
  cursor: text;
}

.photo-actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.m-shots {
  margin-bottom: 10px;
}

.photo-actions button,
.extra-toggle {
  display: flex;
  align-items: center;
  gap: 6px;
  font: inherit;
  font-size: 15px;
  color: var(--ink);
  border: 0;
  background: transparent;
  min-height: 48px;
  cursor: pointer;
}

.photo-actions button {
  justify-content: center;
  padding: 0 4px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
}

.photo-actions button:active {
  background: var(--bg);
}

.extra-card {
  padding-block: 12px;
}

.extra-card > .m-label {
  margin-bottom: 0;
}

.extra-toggle {
  width: 100%;
  font-weight: 600;
  margin: -8px 0;
  padding: 0;
}

.extra-action {
  margin-left: auto;
  font-size: 14px;
  font-weight: 500;
  color: var(--accent-deep);
}

.extras {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--line-light);
}

.extras .m-label {
  font-size: 14px;
  font-weight: 500;
}

.submit-area {
  max-width: 620px;
  margin: 0 auto;
}

.submit-error {
  margin-bottom: 8px;
  color: var(--accent-deep);
  font-size: 14px;
  text-align: center;
}

/* 蜜罐：裁切隐藏，禁止接收点击，避免盖住底部提交按钮 */
.hp-fax {
  position: absolute !important;
  width: 1px !important;
  height: 1px !important;
  padding: 0 !important;
  margin: -1px !important;
  overflow: hidden !important;
  clip: rect(0, 0, 0, 0);
  clip-path: inset(50%);
  border: 0 !important;
  pointer-events: none !important;
}
.hp-fax .m-input {
  min-height: 0 !important;
  width: 1px !important;
  pointer-events: none !important;
}
</style>
