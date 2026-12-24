/**
 * 移动端图片上传前的本地压缩。
 *
 * 手机原图普遍 5~12MB，而后端访客策略只放行 5MB，不压必失败；
 * 这是移动表单最常见的「点了没反应」来源。报修场景 1600px 长边完全够用。
 */
const MAX_EDGE = 1600
const QUALITY = 0.8
const BITMAP_TIMEOUT_MS = 8000
const IMAGE_TIMEOUT_MS = 15000

function withTimeout(task, ms, message) {
  let timer
  const timeout = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error(message)), ms)
  })
  return Promise.race([task, timeout]).finally(() => clearTimeout(timer))
}

async function decodeImage(file) {
  if (typeof createImageBitmap === 'function') {
    let pending
    try {
      pending = createImageBitmap(file)
      return await withTimeout(pending, BITMAP_TIMEOUT_MS, '图片解码超时')
    } catch {
      // 部分手机解码不返回，改用原生图片加载。迟到的位图仍需释放。
      pending?.then(bitmap => bitmap.close?.(), () => {})
    }
  }

  const image = new Image()
  const url = URL.createObjectURL(file)
  try {
    const loaded = new Promise((resolve, reject) => {
      image.onload = () => resolve(image)
      image.onerror = () => {
        const heic = /heic|heif/i.test(file.type) || /\.hei[cf]$/i.test(file.name)
        reject(new Error(heic
          ? 'iPhone 的 HEIC 格式暂不支持，请在设置里打开「兼容性优先」后重拍'
          : '图片读取失败，请换一张试试'))
      }
      image.src = url
    })
    return await withTimeout(loaded, IMAGE_TIMEOUT_MS, '图片读取超时，请重新选择照片')
  } finally {
    image.onload = image.onerror = null
    URL.revokeObjectURL(url)
  }
}

export async function compressImage(file, { maxEdge = MAX_EDGE, quality = QUALITY } = {}) {
  if (!file) throw new Error('没有选中文件')

  const bitmap = await decodeImage(file)
  const scale = Math.min(1, maxEdge / Math.max(bitmap.width, bitmap.height))
  const width = Math.max(1, Math.round(bitmap.width * scale))
  const height = Math.max(1, Math.round(bitmap.height * scale))

  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  try {
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('图片压缩失败，请换一张试试')
    ctx.drawImage(bitmap, 0, 0, width, height)
  } finally {
    bitmap.close?.()
  }

  try {
    const encoded = new Promise(resolve => canvas.toBlob(resolve, 'image/jpeg', quality))
    const blob = await withTimeout(encoded, IMAGE_TIMEOUT_MS, '图片压缩超时，请重新选择照片')
    if (!blob) throw new Error('图片压缩失败，请换一张试试')
    return new File([blob], replaceExt(file.name, 'jpg'), { type: 'image/jpeg', lastModified: Date.now() })
  } finally {
    canvas.width = canvas.height = 0
  }
}

function replaceExt(name, ext) {
  const base = (name || 'photo').replace(/\.[^.]*$/, '')
  return `${base}.${ext}`
}
