import http from './http'

// --- 模板 ---
// enabledOnly=true 给填写页；false 给模板管理页
export async function inspectionTemplateTree(enabledOnly = false) {
  return await http.get('/inspection/templates', { params: { enabledOnly } })
}

export async function inspectionGroupCreate(payload) {
  return await http.post('/inspection/templates/groups', payload)
}

export async function inspectionGroupUpdate(id, payload) {
  return await http.put(`/inspection/templates/groups/${id}`, payload)
}

export async function inspectionItemCreate(payload) {
  return await http.post('/inspection/templates/items', payload)
}

export async function inspectionItemUpdate(id, payload) {
  return await http.put(`/inspection/templates/items/${id}`, payload)
}

// --- 巡检单 ---
export async function inspectionToday() {
  return await http.get('/inspection/records/today')
}

export async function inspectionSave(payload) {
  return await http.post('/inspection/records', payload)
}

export async function inspectionRecordPage(params) {
  return await http.get('/inspection/records', { params })
}

export async function inspectionRecordDetail(id) {
  return await http.get(`/inspection/records/${id}`)
}

export async function inspectionRecordReview(id) {
  return await http.post(`/inspection/records/${id}/review`)
}

export async function inspectionRecordDelete(id) {
  return await http.delete(`/inspection/records/${id}`)
}

// 导出/批量打印数据源：勾选 ids 或按筛选条件，后端上限 500 单
export async function inspectionRecordExport(params) {
  return await http.get('/inspection/records/export', { params, timeout: 60000 })
}

// P2：已提交巡检单的异常项转内部工单（urgency 可选，缺省按普通）
export async function inspectionItemToTicket(recordId, itemId, payload) {
  return await http.post(`/inspection/records/${recordId}/items/${itemId}/ticket`, payload || {})
}