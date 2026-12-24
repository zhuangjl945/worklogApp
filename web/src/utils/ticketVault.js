/**
 * 仅供旧记录迁移或浏览器无法保存设备凭证时临时使用。
 * 免密列表由服务端根据 HttpOnly Cookie 返回，关联成功后清理对应的会话密码。
 * accessToken 是本机存储的既有字段名，装的就是那 6 位查询密码，改名会让老记录读不出来。
 */
const KEY = 'my_tickets_v1'
// 浏览器禁用会话存储或空间不足时，仍可在当前页面内查询和打开详情。
let memoryList = null

// 审计 M-8：查询密码属敏感数据，改放 sessionStorage；老 localStorage 记录一次性迁移后删除
try {
  const legacy = localStorage.getItem(KEY)
  if (legacy) {
    if (!sessionStorage.getItem(KEY)) sessionStorage.setItem(KEY, legacy)
    localStorage.removeItem(KEY)
  }
} catch { /* 隐私模式等异常忽略 */ }

function readAll() {
  if (memoryList) return memoryList
  try {
    const raw = sessionStorage.getItem(KEY)
    const list = raw ? JSON.parse(raw) : []
    return Array.isArray(list) ? list : []
  } catch {
    return []
  }
}

function writeAll(list) {
  try {
    sessionStorage.setItem(KEY, JSON.stringify(list))
    memoryList = null
  } catch {
    memoryList = list
  }
}

export function saveTicket(ticketNo, accessToken, title) {
  if (!ticketNo || !accessToken) return
  const list = readAll().filter((t) => t.ticketNo !== ticketNo)
  list.unshift({ ticketNo, accessToken, title: title || '', savedAt: Date.now() })
  writeAll(list)
}

export function listTickets() {
  return readAll().map(item => ({ ...item }))
}

export function getAccessToken(ticketNo) {
  if (!ticketNo) return ''
  const hit = readAll().find((t) => t.ticketNo === String(ticketNo).toUpperCase())
  return hit ? hit.accessToken : ''
}

export function forgetTicket(ticketNo) {
  writeAll(readAll().filter((t) => t.ticketNo !== ticketNo))
}
