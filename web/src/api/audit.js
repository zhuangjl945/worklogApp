import http from './http'

/** 操作日志分页：keyword 搜账号/姓名，module 精确筛，success 1/0，时间 yyyy-MM-dd HH:mm:ss */
export async function opLogPage(params) {
  return await http.get('/audit/op-logs', { params })
}

/** 登录日志分页：成功失败都有，失败带原因 */
export async function loginLogPage(params) {
  return await http.get('/audit/login-logs', { params })
}

/** 模块下拉选项：来自后端目录登记，不查库 */
export async function auditModules() {
  return await http.get('/audit/modules')
}