// ---------------------------------------------------------------------------
// 地图：高德静态地图底图 + Canvas 叠加路线（Web 墨卡托投影 + 内存 / CacheStorage 缓存）
// ---------------------------------------------------------------------------

const TILE_SIZE = 256
const IMAGE_SCALE = 2
const MAX_STATIC_MAP_SIZE = 1024
const MIN_ZOOM = 1
const MAX_ZOOM = 17
const MIN_NORM_SPAN = 1e-6
const MAX_MERCATOR_LAT = 85.05112878
const SHANGHAI_LNG = 121.4737
const SHANGHAI_LAT = 31.2304
const STATIC_MAP_CACHE_NAME = 'yitang-static-maps'

function plottable(p) {
  return !!p && isFinite(p.lng) && isFinite(p.lat) && !(p.lng === 0 && p.lat === 0)
}

function parsePolyline(raw) {
  if (!raw || typeof raw !== 'string') return []
  const out = []
  for (const piece of raw.split(';')) {
    const idx = piece.indexOf(',')
    if (idx <= 0) continue
    const lng = Number(piece.slice(0, idx))
    const lat = Number(piece.slice(idx + 1))
    if (isFinite(lng) && isFinite(lat)) out.push({ lng, lat })
  }
  return out
}

const legPointsCache = new WeakMap()
function getLegPoints(leg) {
  let pts = legPointsCache.get(leg)
  if (pts) return pts
  const poly = parsePolyline(leg.polyline).filter(plottable)
  if (poly.length > 0) {
    pts = poly
  } else {
    const fallback = []
    if (leg.from && plottable(leg.from.location)) fallback.push(leg.from.location)
    if (leg.to && plottable(leg.to.location)) fallback.push(leg.to.location)
    pts = fallback
  }
  legPointsCache.set(leg, pts)
  return pts
}

function routePoints(route) {
  const out = []
  if (!route || !Array.isArray(route.legs)) return out
  for (const leg of route.legs) {
    for (const p of getLegPoints(leg)) out.push(p)
  }
  return out
}

function legColorHex(leg) {
  if (leg.kind === 'WALK') return CANVAS_COLORS.WALK
  if (leg.kind === 'RIDE') return CANVAS_COLORS.RIDE
  if (leg.kind === 'TRAIN') return CANVAS_COLORS.TRAIN
  if (leg.kind === 'TRANSIT') return leg.vehicle === 'METRO' ? CANVAS_COLORS.METRO : CANVAS_COLORS.BUS
  return CANVAS_COLORS.TAXI
}

function normX(lng) { return (lng + 180.0) / 360.0 }

function normY(lat) {
  const clamped = clamp(lat, -MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
  const rad = clamped * Math.PI / 180.0
  return (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) / 2.0
}

function latFromNormY(y) {
  return Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * y))) * 180.0 / Math.PI
}

function fmtCoord(value) { return Number(value).toFixed(6) }

function makeFitSpec(points, viewW, viewH, paddingCss) {
  let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity
  for (const p of points) {
    const x = normX(p.lng)
    const y = normY(p.lat)
    if (x < minX) minX = x
    if (x > maxX) maxX = x
    if (y < minY) minY = y
    if (y > maxY) maxY = y
  }
  const center = {
    lng: (minX + maxX) / 2.0 * 360.0 - 180.0,
    lat: latFromNormY((minY + maxY) / 2.0),
  }
  const logicalW = clamp(Math.ceil(viewW / IMAGE_SCALE), 1, MAX_STATIC_MAP_SIZE)
  const logicalH = clamp(Math.ceil(viewH / IMAGE_SCALE), 1, MAX_STATIC_MAP_SIZE)
  const screenPerLogical = Math.max(viewW / logicalW, viewH / logicalH)
  const padding = Math.min(paddingCss, Math.min(viewW, viewH) / 3)
  const availableW = Math.max(1, viewW - padding * 2)
  const availableH = Math.max(1, viewH - padding * 2)
  const spanX = Math.max(maxX - minX, MIN_NORM_SPAN)
  const spanY = Math.max(maxY - minY, MIN_NORM_SPAN)
  const zoomX = Math.log2(availableW / (spanX * TILE_SIZE * screenPerLogical))
  const zoomY = Math.log2(availableH / (spanY * TILE_SIZE * screenPerLogical))
  const zoom = clamp(Math.floor(Math.min(zoomX, zoomY)), MIN_ZOOM, MAX_ZOOM)
  return {
    center, zoom, logicalW, logicalH, viewW, viewH, screenPerLogical,
  }
}

function makePointSpec(point, viewW, viewH) {
  const center = plottable(point) ? point : { lng: SHANGHAI_LNG, lat: SHANGHAI_LAT }
  const logicalW = clamp(Math.ceil(viewW / IMAGE_SCALE), 1, MAX_STATIC_MAP_SIZE)
  const logicalH = clamp(Math.ceil(viewH / IMAGE_SCALE), 1, MAX_STATIC_MAP_SIZE)
  const screenPerLogical = Math.max(viewW / logicalW, viewH / logicalH)
  return {
    center, zoom: MAX_ZOOM, logicalW, logicalH, viewW, viewH, screenPerLogical,
  }
}

function makeProjection(spec, viewW, viewH) {
  const scale = TILE_SIZE * Math.pow(2, spec.zoom) * spec.screenPerLogical
  const cx = normX(spec.center.lng)
  const cy = normY(spec.center.lat)
  return (p) => ({
    x: viewW / 2.0 + (normX(p.lng) - cx) * scale,
    y: viewH / 2.0 + (normY(p.lat) - cy) * scale,
  })
}

function adaptiveProjection(points, viewW, viewH, paddingCss) {
  let minLng = Infinity, maxLng = -Infinity, minLat = Infinity, maxLat = -Infinity
  for (const p of points) {
    if (p.lng < minLng) minLng = p.lng
    if (p.lng > maxLng) maxLng = p.lng
    if (p.lat < minLat) minLat = p.lat
    if (p.lat > maxLat) maxLat = p.lat
  }
  const midLng = (minLng + maxLng) / 2.0
  const midLat = (minLat + maxLat) / 2.0
  const cosLat = Math.max(Math.cos(midLat * Math.PI / 180.0), 0.01)
  const padding = Math.min(paddingCss, Math.min(viewW, viewH) / 3)
  const availableW = Math.max(1, viewW - padding * 2)
  const availableH = Math.max(1, viewH - padding * 2)
  const xSpan = Math.max((maxLng - minLng) * cosLat, 0.002)
  const ySpan = Math.max(maxLat - minLat, 0.002)
  const scale = Math.min(availableW / xSpan, availableH / ySpan)
  const centerX = viewW / 2.0
  const centerY = viewH / 2.0
  return (p) => ({
    x: centerX + (p.lng - midLng) * cosLat * scale,
    y: centerY - (p.lat - midLat) * scale,
  })
}

function staticMapUrl(spec, key) {
  const params = new URLSearchParams()
  params.set('location', `${fmtCoord(spec.center.lng)},${fmtCoord(spec.center.lat)}`)
  params.set('zoom', String(spec.zoom))
  params.set('size', `${spec.logicalW}*${spec.logicalH}`)
  params.set('scale', String(IMAGE_SCALE))
  params.set('key', key)
  return `https://restapi.amap.com/v3/staticmap?${params.toString()}`
}

// 静态地图底图缓存：内存 Map + Cache Storage（可用时）
const staticMapMemory = new Map()

function loadStaticMap(url) {
  if (staticMapMemory.has(url)) return staticMapMemory.get(url)
  const promise = (async () => {
    let blob = null
    let cache = null
    try {
      if (typeof caches !== 'undefined') {
        cache = await caches.open(STATIC_MAP_CACHE_NAME)
        const matched = await cache.match(url)
        if (matched) {
          const ct = (matched.headers.get('content-type') || '').toLowerCase()
          if (ct.startsWith('image/')) blob = await matched.blob()
        }
      }
    } catch (e) { cache = null }
    if (!blob) {
      try {
        const res = await fetch(url, { method: 'GET' })
        if (!res.ok) return null
        const ct = (res.headers.get('content-type') || '').toLowerCase()
        // 高德参数 / Key 错误时可能返回 HTTP 200 + JSON
        if (!ct.startsWith('image/')) return null
        blob = await res.blob()
        if (blob.size > 8 * 1024 * 1024) return null
        if (cache) {
          try {
            await cache.put(url, new Response(blob, { headers: { 'Content-Type': ct } }))
          } catch (e) { /* 存储配额或 file:// 限制：忽略，仅用内存 */ }
        }
      } catch (e) {
        return null
      }
    }
    if (!blob) return null
    const objectUrl = URL.createObjectURL(blob)
    try {
      const img = await new Promise((resolve, reject) => {
        const im = new Image()
        im.onload = () => resolve(im)
        im.onerror = () => reject(new Error('decode failed'))
        im.src = objectUrl
      })
      setTimeout(() => URL.revokeObjectURL(objectUrl), 60000)
      return img
    } catch (e) {
      URL.revokeObjectURL(objectUrl)
      return null
    }
  })()
  staticMapMemory.set(url, promise)
  promise.then((img) => {
    if (!img && staticMapMemory.get(url) === promise) staticMapMemory.delete(url)
  })
  return promise
}

const canvasTokens = new WeakMap()

function roundRectPath(ctx, x, y, w, h, r) {
  const rad = Math.min(r, w / 2, h / 2)
  ctx.beginPath()
  ctx.moveTo(x + rad, y)
  ctx.arcTo(x + w, y, x + w, y + h, rad)
  ctx.arcTo(x + w, y + h, x, y + h, rad)
  ctx.arcTo(x, y + h, x, y, rad)
  ctx.arcTo(x, y, x + w, y, rad)
  ctx.closePath()
}

function drawMapDot(ctx, point, radius, color) {
  ctx.beginPath()
  ctx.arc(point.x, point.y, radius + 2, 0, Math.PI * 2)
  ctx.fillStyle = '#FFFFFF'
  ctx.fill()
  ctx.beginPath()
  ctx.arc(point.x, point.y, radius, 0, Math.PI * 2)
  ctx.fillStyle = color
  ctx.fill()
}

function drawFallbackGrid(ctx, w, h, dark, mini) {
  if (mini) return
  ctx.save()
  ctx.strokeStyle = dark ? 'rgba(255,255,255,0.055)' : 'rgba(27,31,35,0.055)'
  ctx.lineWidth = 1
  const gap = 44
  for (let x = gap; x < w; x += gap) {
    ctx.beginPath()
    ctx.moveTo(x, 0)
    ctx.lineTo(x, h)
    ctx.stroke()
  }
  for (let y = gap; y < h; y += gap) {
    ctx.beginPath()
    ctx.moveTo(0, y)
    ctx.lineTo(w, y)
    ctx.stroke()
  }
  ctx.restore()
}

function drawRouteOnCtx(ctx, route, project, mini) {
  const dottedWidth = mini ? 2 : 3.2
  const solidWidth = mini ? 2.6 : 4.8
  for (const leg of route.legs) {
    const pts = getLegPoints(leg)
    if (pts.length < 2) continue
    ctx.beginPath()
    const first = project(pts[0])
    ctx.moveTo(first.x, first.y)
    for (let i = 1; i < pts.length; i++) {
      const p = project(pts[i])
      ctx.lineTo(p.x, p.y)
    }
    const dotted = leg.kind === 'WALK'
    ctx.strokeStyle = legColorHex(leg)
    ctx.lineWidth = dotted ? dottedWidth : solidWidth
    ctx.lineCap = 'round'
    ctx.lineJoin = 'round'
    if (dotted) ctx.setLineDash(mini ? [4, 3] : [8, 6])
    else ctx.setLineDash([])
    ctx.stroke()
  }
  ctx.setLineDash([])
}

async function drawRouteOnCanvas(canvas, route, options = {}) {
  if (!canvas) return
  const token = (canvasTokens.get(canvas) || 0) + 1
  canvasTokens.set(canvas, token)

  const rect = canvas.getBoundingClientRect()
  const cssW = Math.round(rect.width || canvas.clientWidth || 0)
  const cssH = Math.round(rect.height || canvas.clientHeight || 0)
  if (cssW <= 0 || cssH <= 0) return

  const dpr = Math.min(window.devicePixelRatio || 1, 3)
  canvas.width = Math.max(1, Math.round(cssW * dpr))
  canvas.height = Math.max(1, Math.round(cssH * dpr))
  const ctx = canvas.getContext('2d')
  if (!ctx) return

  const dark = !!(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches)
  const fallbackBg = dark ? '#20252b' : '#eaeef2'
  const mode = options.mode || 'fit'
  const mini = !!options.mini
  const focus = options.focus || null
  const padding = options.paddingCss != null
    ? options.paddingCss
    : (mini ? 6 : (mode === 'point' ? 24 : 36))
  const routePts = route ? routePoints(route) : []
  const hasFocus = !!(focus && plottable(focus))

  const fillBg = () => {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    ctx.clearRect(0, 0, cssW, cssH)
    ctx.fillStyle = fallbackBg
    ctx.fillRect(0, 0, cssW, cssH)
  }

  if (routePts.length === 0 && !hasFocus) {
    fillBg()
    if (mode === 'point') {
      const p = { lng: SHANGHAI_LNG, lat: SHANGHAI_LAT }
      const spec = makePointSpec(p, cssW, cssH)
      paintMap(canvas, token, ctx, cssW, cssH, dpr, fallbackBg, dark, mini, route, [], focus, spec, mode, null)
      if (state.key) {
        const img = await loadStaticMap(staticMapUrl(spec, state.key))
        if (img) paintMap(canvas, token, ctx, cssW, cssH, dpr, fallbackBg, dark, mini, route, [], focus, spec, mode, img)
      }
    }
    return
  }

  let spec
  if (mode === 'point') {
    const focusPt = hasFocus ? focus : (routePts[0] || { lng: SHANGHAI_LNG, lat: SHANGHAI_LAT })
    spec = makePointSpec(focusPt, cssW, cssH)
  } else {
    spec = makeFitSpec(routePts, cssW, cssH, padding)
  }

  paintMap(canvas, token, ctx, cssW, cssH, dpr, fallbackBg, dark, mini, route, routePts, focus, spec, mode, null)
  if (!state.key) return
  const img = await loadStaticMap(staticMapUrl(spec, state.key))
  if (img) paintMap(canvas, token, ctx, cssW, cssH, dpr, fallbackBg, dark, mini, route, routePts, focus, spec, mode, img)
}

function paintMap(canvas, token, ctx, cssW, cssH, dpr, fallbackBg, dark, mini, route, routePts, focus, spec, mode, img) {
  if (canvasTokens.get(canvas) !== token) return
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.clearRect(0, 0, cssW, cssH)
  ctx.fillStyle = fallbackBg
  ctx.fillRect(0, 0, cssW, cssH)

  let project
  if (img && spec) {
    const destW = spec.logicalW * spec.screenPerLogical
    const destH = spec.logicalH * spec.screenPerLogical
    ctx.drawImage(img, (cssW - destW) / 2, (cssH - destH) / 2, destW, destH)
    project = makeProjection(spec, cssW, cssH)
  } else if (route && routePts.length > 0) {
    const fallbackPadding = mini ? 6 : (mode === 'point' ? 24 : 36)
    project = adaptiveProjection(routePts, cssW, cssH, fallbackPadding)
    drawFallbackGrid(ctx, cssW, cssH, dark, mini)
  } else {
    drawFallbackGrid(ctx, cssW, cssH, dark, mini)
    project = () => ({ x: cssW / 2, y: cssH / 2 })
  }

  if (route && routePts.length > 0) {
    drawRouteOnCtx(ctx, route, project, mini)
    const start = project(routePts[0])
    const end = project(routePts[routePts.length - 1])
    const r = mini ? 3.2 : 7
    drawMapDot(ctx, start, r, CANVAS_COLORS.GREEN)
    drawMapDot(ctx, end, r, CANVAS_COLORS.RED)
  }

  if (focus && plottable(focus)) {
    drawMapDot(ctx, project(focus), mini ? 3.4 : 8, CANVAS_COLORS.FOCUS)
  } else if (mode === 'point' && !(route && routePts.length > 0)) {
    drawMapDot(ctx, project(spec.center), mini ? 3.4 : 8, CANVAS_COLORS.FOCUS)
  }
}

// ---------------------------------------------------------------------------
// 地图弹窗
// ---------------------------------------------------------------------------

function openFullMap() {
  const selected = resolvedSelectedRoute()
  if (!selected) return
  const originLabel = state.planView.origin ? state.planView.origin.name : '起点'
  const destLabel = state.planView.destination ? state.planView.destination.name : '终点'
  const overlay = document.createElement('div')
  overlay.className = 'map-overlay'
  overlay.innerHTML =
    `<canvas id="fullMapCanvas"></canvas>` +
    `<div class="map-topbar">` +
      `<div class="map-title">${esc(originLabel)} → ${esc(destLabel)}</div>` +
      `<button type="button" class="map-close">关闭</button>` +
    `</div>` +
    `<div class="map-note">底图：高德静态地图 · 路线为本地叠加</div>`
  openOverlay(overlay)
  overlay.querySelector('.map-close').addEventListener('click', () => closeOverlay(overlay))
  requestAnimationFrame(() => {
    drawRouteOnCanvas(overlay.querySelector('#fullMapCanvas'), selected, {
      mode: 'fit',
      paddingCss: 40,
    })
  })
}

function openPointMap(route, point) {
  if (!point || !point.location) return
  const overlay = document.createElement('div')
  overlay.className = 'map-overlay'
  overlay.innerHTML =
    `<canvas id="pointMapCanvas"></canvas>` +
    `<div class="map-topbar">` +
      `<div class="map-title">${esc(point.name || '查看地图')}</div>` +
      `<button type="button" class="map-close">关闭</button>` +
    `</div>` +
    `<div class="map-note">高亮位置：${esc(point.name || '换乘点')}</div>`
  openOverlay(overlay)
  overlay.querySelector('.map-close').addEventListener('click', () => closeOverlay(overlay))
  requestAnimationFrame(() => {
    drawRouteOnCanvas(overlay.querySelector('#pointMapCanvas'), route || null, {
      mode: 'point',
      focus: point.location,
      paddingCss: 24,
    })
  })
}

function drawMiniMap() {
  const canvas = document.getElementById('miniMap')
  if (!canvas) return
  const selected = resolvedSelectedRoute()
  if (!selected) return
  drawRouteOnCanvas(canvas, selected, {
    mode: 'fit',
    paddingCss: 6,
    mini: true,
  })
}
