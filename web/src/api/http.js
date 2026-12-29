import axios from 'axios'
import { ElMessage } from 'element-plus'

const http = axios.create({
  baseURL: '/api',
  timeout: 15000
})

/** 视为「权限不足」的返回码：403 来自角色拦截器，40003 来自业务层数据范围判定 */
const FORBIDDEN_CODES = new Set([403, 40003])
const notifiedAt = new Map()

/** 同一条权限提示 3 秒内只弹一次，避免列表/轮询多请求同时失败刷屏 */
function notifyForbidden(msg) {
  const now = Date.now()
  if (now - (notifiedAt.get(msg) || 0) < 3000) return
  notifiedAt.set(msg, now)
  ElMessage.error(msg)
}

/** 不带 Token 的认证接口（登录/验证码/续期）；续期靠 HttpOnly Cookie，带旧 token 反而多余 */
const NO_TOKEN_URLS = new Set(['/auth/login', '/auth/captcha', '/auth/refresh'])

function isNoTokenUrl(url) {
  return NO_TOKEN_URLS.has(url) || NO_TOKEN_URLS.has(`/${url}`)
}

http.interceptors.request.use((config) => {
  if (isNoTokenUrl(config.url)) {
    return config
  }
  const auth = sessionStorage.getItem('access_token')
  if (auth) {
    config.headers = config.headers ?? {}
    config.headers.Authorization = auth
  }
  return config
})

/**
 * 保持登录：401 时先凭长效 Cookie 静默换新 token 再重放原请求，用户无感。
 * 并发 401 共享同一次续期（单飞），避免列表页多请求同时过期时打出一排 refresh。
 * 续期失败才清 token 跳登录页。
 */
let refreshing = null

export function tryRefresh() {
  if (!refreshing) {
    refreshing = http.post('/auth/refresh')
      .then((body) => {
        const data = body?.data
        if (!data?.token) throw new Error('续期失败')
        sessionStorage.setItem('access_token', `${data.tokenType || 'Bearer'} ${data.token}`)
        return true
      })
      .catch(() => false)
      .finally(() => { refreshing = null })
  }
  return refreshing
}

function gotoLogin() {
  sessionStorage.removeItem('access_token')
  if (!location.pathname.startsWith('/login')) {
    const redirect = encodeURIComponent(location.pathname + location.search)
    window.location.href = `/login?redirect=${redirect}`
  }
}

http.interceptors.response.use(
  async (resp) => {
    const body = resp.data ?? {}
    if (typeof body.code !== 'number') {
      return resp
    }

    if (body.code === 0) {
      return body
    }

    if (body.code === 401) {
      const config = resp.config || {}
      // 续期接口自身 401 = Cookie 也失效；已重放过的请求不再续期，防死循环
      if (!isNoTokenUrl(config.url) && !config._retried) {
        const ok = await tryRefresh()
        if (ok) {
          config._retried = true
          config.headers = config.headers ?? {}
          config.headers.Authorization = sessionStorage.getItem('access_token')
          return http.request(config)
        }
      }
      if (!isNoTokenUrl(config.url)) {
        gotoLogin()
      }
    }

    // 角色门槛（403 / 业务码 40003）统一提示一次：
    // 不少调用点是静默 catch 的（看板切范围、后台轮询），不提示的话按钮就像坏了
    if (FORBIDDEN_CODES.has(body.code)) {
      notifyForbidden(body.msg || '当前角色无权执行该操作')
    }

    const err = new Error(body.msg || '请求失败')
    err.code = body.code
    return Promise.reject(err)
  },
  (error) => Promise.reject(error)
)

export default http
