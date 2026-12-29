import * as XLSX from 'xlsx'
import { resultText, ticketStatusText } from './inspectionPrint'

/**
 * 巡检数据 Excel 导出（复用项目已有 SheetJS，与 dbDictExcel.js 同一依赖）。
 * 两种粒度：
 *  - exportInspectionSummary：一行一单的汇总表（记录列表页用）
 *  - exportInspectionDetail：一行一巡检项的明细表（单张/批量导出用）
 */

function fmtTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 19) : ''
}

function download(wb, filename) {
  XLSX.writeFile(wb, filename)
}

/** 汇总导出：一行一单 */
export function exportInspectionSummary(records, filenamePrefix = '日常巡检记录') {
  const rows = (records || []).map((r) => ({
    巡检日期: r.inspectDate || '',
    巡检人: r.userName || '',
    状态: r.status === 2 ? '已提交' : '草稿',
    异常项数: r.abnormalCount ?? 0,
    备注: r.remark || '',
    复核人: r.reviewerName || '',
    复核时间: fmtTime(r.reviewTime),
    提交时间: fmtTime(r.updateTime)
  }))
  const ws = XLSX.utils.json_to_sheet(rows)
  ws['!cols'] = [
    { wch: 12 }, { wch: 10 }, { wch: 8 }, { wch: 8 },
    { wch: 40 }, { wch: 10 }, { wch: 20 }, { wch: 20 }
  ]
  const wb = XLSX.utils.book_new()
  XLSX.utils.book_append_sheet(wb, ws, '巡检记录')
  download(wb, `${filenamePrefix}_${new Date().toISOString().slice(0, 10)}.xlsx`)
}

/** 明细导出：一行一巡检项，多单连排 */
export function exportInspectionDetail(details, filenamePrefix = '日常巡检明细') {
  const rows = []
  for (const d of details || []) {
    const r = d?.record || {}
    for (const it of d?.items || []) {
      rows.push({
        巡检日期: r.inspectDate || '',
        巡检人: r.userName || '',
        分组: it.groupName || '',
        巡检项: it.itemName || '',
        巡检要点: it.checkPoints || '',
        结果: resultText(it.result),
        实测值: it.valueText ? it.valueText + (it.valueUnit ? ' ' + it.valueUnit : '') : '',
        异常说明: it.abnormalDesc || '',
        关联工单: it.ticketNo ? it.ticketNo + (ticketStatusText(it.ticketStatus) ? `（${ticketStatusText(it.ticketStatus)}）` : '') : '',
        整单备注: r.remark || '',
        复核人: r.reviewerName || '',
        复核时间: fmtTime(r.reviewTime)
      })
    }
  }
  const ws = XLSX.utils.json_to_sheet(rows)
  ws['!cols'] = [
    { wch: 12 }, { wch: 10 }, { wch: 14 }, { wch: 24 }, { wch: 44 },
    { wch: 8 }, { wch: 12 }, { wch: 40 }, { wch: 20 }, { wch: 30 }, { wch: 10 }, { wch: 20 }
  ]
  const wb = XLSX.utils.book_new()
  XLSX.utils.book_append_sheet(wb, ws, '巡检明细')
  download(wb, `${filenamePrefix}_${new Date().toISOString().slice(0, 10)}.xlsx`)
}