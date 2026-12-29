/**
 * 日常巡检单 A4 竖版打印模板。
 *
 * 与 labelPrint.js 同一套路：拼独立 HTML 打印文档 → 新窗口 → 触发打印，
 * 不依赖管理端页面的任何样式。区别在于这是 A4 台账纸而不是热敏标签：
 * 一单可能跨多页，分组表头跨页重复（thead），签名栏钉在最后一单末尾。
 *
 * 手写签名栏是刻意保留的：机房巡检纸质单据要巡检人/复核人签字存档，
 * 电子复核只作系统留痕，不替代纸面签字。
 */

const RESULT_TEXT = { 0: '未填', 1: '正常', 2: '异常', 3: '不适用' }

export function resultText(v) {
  return RESULT_TEXT[v] || '未填'
}

// 与后端 TicketStatus 枚举同口径；巡检明细联查只带数值状态，文案在前端映射
const TICKET_STATUS_TEXT = { 0: '待受理', 10: '处理中', 20: '待确认', 30: '已完成', 40: '已关闭', 50: '已驳回' }

export function ticketStatusText(v) {
  return TICKET_STATUS_TEXT[v] || ''
}

/** 关联工单单元格：工单号（状态），未转单为空 */
function ticketCell(it) {
  if (!it.ticketNo) return ''
  const st = ticketStatusText(it.ticketStatus)
  return esc(it.ticketNo) + (st ? `（${st}）` : '')
}

function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function fmtTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

const DOC_CSS =
  '@page{size:A4 portrait;margin:14mm 12mm}' +
  'html,body{margin:0;padding:0;background:#fff;color:#000;' +
  'font-family:"SimSun","Songti SC","Microsoft YaHei",serif;font-size:10.5pt}' +
  /* 一单一节：单与单之间强制分页，单内允许自然跨页 */
  '.sheet{page-break-after:always;break-after:page}' +
  '.sheet:last-child{page-break-after:auto;break-after:auto}' +
  '.hd{text-align:center;font-size:16pt;font-weight:700;letter-spacing:2pt;margin:0 0 4mm}' +
  '.meta{display:flex;flex-wrap:wrap;gap:2mm 8mm;font-size:10pt;margin-bottom:3mm}' +
  '.meta b{font-weight:700}' +
  'table{width:100%;border-collapse:collapse;table-layout:fixed}' +
  'th,td{border:0.35mm solid #000;padding:1.6mm 2mm;font-size:9.5pt;vertical-align:top;' +
  'word-break:break-all;line-height:1.45}' +
  'thead{display:table-header-group}' +
  'th{background:#f0f0f0;text-align:center;font-weight:700}' +
  /* 分组行跨页时不拆散 */
  'tr{page-break-inside:avoid;break-inside:avoid}' +
  '.grp td{background:#e8e8e8;font-weight:700;font-size:10pt}' +
  '.c{text-align:center}' +
  '.abn{font-weight:700}' +
  '.rmk{margin-top:3mm;font-size:10pt}' +
  '.sum{margin-top:3mm;font-size:10pt}' +
  '.sign{display:flex;justify-content:space-between;margin-top:10mm;font-size:10.5pt;' +
  'page-break-inside:avoid;break-inside:avoid}' +
  '.sign span{display:inline-block;min-width:60mm}' +
  '.line{display:inline-block;border-bottom:0.3mm solid #000;min-width:32mm;height:5mm;vertical-align:bottom}' +
  '.ft{margin-top:6mm;font-size:8.5pt;color:#333;text-align:right}'

/**
 * 一张巡检单的 HTML 片段。
 * @param detail {{record:object, items:Array}} 后端 RecordDetail 结构
 */
export function inspectionSheetMarkup(detail) {
  const r = detail?.record || {}
  const items = detail?.items || []
  const groups = []
  const byGroup = new Map()
  for (const it of items) {
    const key = it.groupName || '其他'
    if (!byGroup.has(key)) {
      byGroup.set(key, [])
      groups.push(key)
    }
    byGroup.get(key).push(it)
  }

  let rows = ''
  let seq = 0
  for (const g of groups) {
    rows += `<tr class="grp"><td colspan="7">${esc(g)}</td></tr>`
    for (const it of byGroup.get(g)) {
      seq += 1
      const abnormal = it.result === 2
      const valueCell = it.valueText
        ? esc(it.valueText) + (it.valueUnit ? ' ' + esc(it.valueUnit) : '')
        : ''
      rows +=
        '<tr>' +
        `<td class="c">${seq}</td>` +
        `<td>${esc(it.itemName)}</td>` +
        `<td>${esc(it.checkPoints || '')}</td>` +
        `<td class="c${abnormal ? ' abn' : ''}">${esc(resultText(it.result))}</td>` +
        `<td class="c">${valueCell}</td>` +
        `<td>${esc(it.abnormalDesc || '')}</td>` +
        `<td class="c">${ticketCell(it)}</td>` +
        '</tr>'
    }
  }

  const statusText = r.status === 2 ? '已提交' : '草稿'
  const reviewText = r.reviewerName
    ? `${esc(r.reviewerName)}（${fmtTime(r.reviewTime)}）`
    : '未复核'

  return (
    '<div class="sheet">' +
    '<div class="hd">机房日常巡检单</div>' +
    '<div class="meta">' +
    `<span><b>巡检日期：</b>${esc(r.inspectDate || '')}</span>` +
    `<span><b>巡检人：</b>${esc(r.userName || '')}</span>` +
    `<span><b>状态：</b>${statusText}</span>` +
    `<span><b>异常项：</b>${r.abnormalCount ?? 0} 项</span>` +
    `<span><b>复核：</b>${reviewText}</span>` +
    '</div>' +
    '<table>' +
    '<colgroup><col style="width:7%"><col style="width:20%"><col style="width:30%">' +
    '<col style="width:9%"><col style="width:11%"><col style="width:13%"><col style="width:10%"></colgroup>' +
    '<thead><tr><th>序号</th><th>巡检项</th><th>巡检要点</th><th>结果</th><th>实测值</th><th>异常说明</th><th>关联工单</th></tr></thead>' +
    `<tbody>${rows}</tbody>` +
    '</table>' +
    (r.remark ? `<div class="rmk"><b>备注：</b>${esc(r.remark)}</div>` : '') +
    '<div class="sign">' +
    '<span>巡检人签字：<i class="line"></i></span>' +
    '<span>复核人签字：<i class="line"></i></span>' +
    '<span>日期：<i class="line"></i></span>' +
    '</div>' +
    `<div class="ft">打印时间：${new Date().toLocaleString('zh-CN', { hour12: false })}</div>` +
    '</div>'
  )
}

/** 组装完整打印文档（支持多单批量，一单一节） */
export function buildInspectionDocument(details) {
  const body = (details || []).map(inspectionSheetMarkup).join('')
  return (
    '<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">' +
    '<title>机房日常巡检单</title><style>' + DOC_CSS + '</style></head><body>' + body + '</body></html>'
  )
}

/**
 * 打开打印窗口并触发打印。
 * @param details RecordDetail 数组（单张传一个元素即可）
 * @returns {{ok:boolean,message:string,pages:number}}
 */
export function openInspectionPrint(details) {
  const list = (details || []).filter((d) => d && d.record)
  if (!list.length) {
    return { ok: false, message: '没有可打印的巡检单', pages: 0 }
  }
  const win = window.open('', '_blank', 'width=900,height=760')
  if (!win) {
    return { ok: false, message: '浏览器拦截了打印窗口，请允许本页弹窗后重试', pages: 0 }
  }
  win.document.write(buildInspectionDocument(list))
  win.document.close()
  win.focus()
  // 等表格完成排版再触发，避免打出空白页
  setTimeout(() => {
    try {
      win.print()
    } catch (e) {
      // 用户取消打印不打扰，窗口留着可手动 Ctrl+P
    }
  }, 400)
  return { ok: true, message: `已生成 ${list.length} 张巡检单打印页`, pages: list.length }
}