import http from './http'

export async function fetchCaptcha() {
  return await http.get('/auth/captcha')
}

export async function login(username, password, captchaId, captchaCode, rememberMe = true) {
  return await http.post('/auth/login', { username, password, captchaId, captchaCode, rememberMe })
}

/** 保持登录续期：短效 token 过期后凭 HttpOnly Cookie 静默换新，失败才需要重新登录 */
export async function refresh() {
  return await http.post('/auth/refresh')
}

/** 退出登录：服务端吊销 token 并作废保持登录凭证（幂等，token 过期也能调） */
export async function logout() {
  return await http.post('/auth/logout')
}

export async function me() {
  return await http.get('/auth/me')
}

export async function changePassword(payload) {
  return await http.post('/auth/password', payload)
}
