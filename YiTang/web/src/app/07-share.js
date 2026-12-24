// ---------------------------------------------------------------------------
// 长按路线卡片生成分享图（Canvas 自绘完整长卡片，无需外部库）
// ---------------------------------------------------------------------------

const SHARE_FONT = '-apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "Noto Sans SC", sans-serif'
const SHARE_C = {
  bg: '#F5F6F8',
  card: '#FFFFFF',
  text: '#1B1F23',
  muted: '#5A6570',
  faint: '#8C959F',
  border: 'rgba(27,31,35,0.12)',
  surface2: '#EEF1F4',
  primary: '#1F6FEB',
  red: '#CF222E',
  warnBg: 'rgba(207,34,46,0.12)',
}

let shareMeasureContext = null
function getShareMeasureContext() {
  if (!shareMeasureContext) {
    shareMeasureContext = document.createElement('canvas').getContext('2d')
  }
  return shareMeasureContext
}

function shareMeasureWidth(text, size, weight) {
  const ctx = getShareMeasureContext()
  ctx.font = `${weight || 400} ${size}px ${SHARE_FONT}`
  return ctx.measureText(String(text == null ? '' : text)).width
}

function shareWrapText(text, maxWidth, size, weight) {
  const ctx = getShareMeasureContext()
  ctx.font = `${weight || 400} ${size}px ${SHARE_FONT}`
  const out = []
  const raw = String(text == null ? '' : text)
  for (const para of raw.split('\n')) {
    if (!para) {
      out.push('')
      continue
    }
    let line = ''
    for (const ch of para) {
      const test = line + ch
      if (line && ctx.measureText(test).width > maxWidth) {
        out.push(line)
        line = ch
      } else {
        line = test
      }
    }
    out.push(line)
  }
  return out
}

function shareBadgeData(badge) {
  const map = {
    METRO: { color: '#1F6FEB', bg: 'rgba(31,111,235,0.12)', fallback: '地铁', icon: 'rail' },
    BUS: { color: '#D1242F', bg: 'rgba(209,36,47,0.12)', fallback: '公交', icon: 'bus' },
    TRAIN: { color: '#8250DF', bg: 'rgba(130,80,223,0.12)', fallback: '火车', icon: 'rail' },
    WALK: { color: '#5A6570', bg: 'rgba(90,101,112,0.14)', fallback: '步行', icon: 'walk' },
  }
  const s = map[badge.kind] || map.WALK
  const label = badge.kind === 'WALK' ? '步行' : (badge.line || s.fallback)
  const textW = shareMeasureWidth(label, 16, 600)
  return {
    kind: badge.kind,
    icon: s.icon,
    label,
    color: s.color,
    bg: s.bg,
    w: 10 + 14 + 5 + textW + 10,
  }
}

function buildShareOps(scored, originLabel, destLabel) {
  const route = scored.route || {}
  ensureRouteComputed(route)
  const W = 720
  const PAD = 26
  const CARD_PAD = 24
  const CARD_X = PAD
  const CARD_W = W - PAD * 2
  const INNER_X = CARD_X + CARD_PAD
  const INNER_W = CARD_W - CARD_PAD * 2
  const ops = []
  let y = 30

  // 顶部品牌
  ops.push({ type: 'rect', x: PAD, y, w: 42, h: 42, r: 12, fill: SHARE_C.primary })
  ops.push({ type: 'text', text: '一', x: PAD + 21, y: y + 22, size: 24, weight: 700, color: '#FFFFFF', align: 'center' })
  ops.push({ type: 'text', text: '一趟', x: PAD + 54, y: y + 13, size: 22, weight: 700, color: SHARE_C.text })
  ops.push({ type: 'text', text: '路线方案', x: PAD + 54, y: y + 34, size: 14, weight: 500, color: SHARE_C.muted })
  const now = new Date()
  const dateText = `${now.getFullYear()}-${pad2(now.getMonth() + 1)}-${pad2(now.getDate())} ${pad2(now.getHours())}:${pad2(now.getMinutes())}`
  ops.push({ type: 'text', text: dateText, x: W - PAD, y: y + 21, size: 14, weight: 500, color: SHARE_C.faint, align: 'right' })
  y += 42 + 20

  // 起终点标题
  const tripLines = shareWrapText(`${originLabel} → ${destLabel}`, W - PAD * 2, 25, 700)
  tripLines.forEach((line, i) => {
    ops.push({ type: 'text', text: line, x: PAD, y: y + i * 36 + 18, size: 25, weight: 700, color: SHARE_C.text })
  })
  y += tripLines.length * 36 + 18

  // 卡片：先记下插入背景的位置，布局完成后插到内容前面
  const cardY = y
  const cardBgIndex = ops.length
  let cy = cardY + CARD_PAD

  // 首行：时长 + 换乘 + 票价
  const durText = durationText(route.durationS)
  const transText = transfersText(route.transfers)
  const fareText = `¥${formatFare(route.fareYuan)}`
  const durW = shareMeasureWidth(durText, 34, 700)
  const transW = shareMeasureWidth(transText, 17, 500)
  const fareW = shareMeasureWidth(fareText, 24, 700)
  const headCy = cy + 22
  ops.push({ type: 'text', text: durText, x: INNER_X, y: headCy, size: 34, weight: 700, color: SHARE_C.text })
  ops.push({ type: 'text', text: transText, x: INNER_X + durW + 12, y: headCy + 5, size: 17, weight: 500, color: SHARE_C.muted })
  ops.push({ type: 'text', text: fareText, x: INNER_X + INNER_W, y: headCy, size: 24, weight: 700, color: SHARE_C.text, align: 'right' })
  cy += 48

  // 线路胶囊：优先放首行票价左边，放不下整组换到下一行并折行
  const badgeGap = 6
  const badges = routeLineBadges(route).map(shareBadgeData)
  const badgesW = badges.reduce((sum, b) => sum + b.w, 0) + badgeGap * Math.max(0, badges.length - 1)
  const inlineAvailable = INNER_W - (durW + 12 + transW) - fareW - 16
  if (badges.length > 0 && badgesW <= inlineAvailable) {
    let bx = INNER_X + INNER_W - fareW - 16 - badgesW
    for (const b of badges) {
      ops.push({ type: 'badge', x: bx, y: headCy, w: b.w, icon: b.icon, label: b.label, color: b.color, bg: b.bg })
      bx += b.w + badgeGap
    }
    cy += 6
  } else {
    let bx = INNER_X
    let by = cy + 14
    for (const b of badges) {
      if (bx > INNER_X && bx + b.w > INNER_X + INNER_W) {
        bx = INNER_X
        by += 34
      }
      ops.push({ type: 'badge', x: bx, y: by, w: b.w, icon: b.icon, label: b.label, color: b.color, bg: b.bg })
      bx += b.w + badgeGap
    }
    cy = by + 14 + 12
  }

  // 方案标签
  const tags = Array.isArray(scored.tags) ? scored.tags.slice() : []
  if (tags.length > 0) {
    tags.sort((a, b) => {
      const ia = TAG_ORDER.indexOf(a)
      const ib = TAG_ORDER.indexOf(b)
      return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib)
    })
    const tagGap = 8
    let tx = INNER_X
    let ty = cy + 13
    for (const tag of tags) {
      const label = tagText(tag)
      const tw = shareMeasureWidth(label, 15, 600)
      const chipW = tw + 18
      if (tx > INNER_X && tx + chipW > INNER_X + INNER_W) {
        tx = INNER_X
        ty += 34
      }
      const highlight = tag === 'RECOMMENDED'
      const warn = tag === 'HAS_TAXI'
      ops.push({
        type: 'rect',
        x: tx,
        y: ty - 13,
        w: chipW,
        h: 26,
        r: 6,
        fill: highlight ? SHARE_C.primary : (warn ? SHARE_C.warnBg : SHARE_C.surface2),
      })
      ops.push({
        type: 'text',
        text: label,
        x: tx + 9,
        y: ty,
        size: 15,
        weight: 600,
        color: highlight ? '#FFFFFF' : (warn ? SHARE_C.red : SHARE_C.muted),
      })
      tx += chipW + tagGap
    }
    cy = ty + 13 + 12
  } else {
    cy += 2
  }

  // 分段条
  const legs = Array.isArray(route.legs) ? route.legs : []
  const rawSegs = legs.map((leg) => ({ weight: Math.max(30, Number(leg && leg.durationS) || 0), color: legColorHex(leg || {}) }))
  const totalWeight = rawSegs.reduce((sum, s) => sum + s.weight, 0) || 1
  const barSegments = rawSegs.map((s) => ({ frac: s.weight / totalWeight, color: s.color }))
  ops.push({ type: 'bar', x: INNER_X, y: cy, w: INNER_W, h: 12, segments: barSegments })
  cy += 12 + 14

  // 距离与乘车段
  const metaText = `步行 ${distanceText(route.walkDistanceM)}` +
    (route.rideDistanceM > 0 ? ` · 骑行 ${distanceText(route.rideDistanceM)}` : '') +
    ` · ${route.boardCount} 段乘车`
  const metaLines = shareWrapText(metaText, INNER_W, 16, 400)
  metaLines.forEach((line, i) => {
    ops.push({ type: 'text', text: line, x: INNER_X, y: cy + i * 24 + 12, size: 16, weight: 400, color: SHARE_C.muted })
  })
  cy += metaLines.length * 24 + 14

  // 分隔线
  ops.push({ type: 'line', x1: INNER_X, y1: cy, x2: INNER_X + INNER_W, y2: cy, color: SHARE_C.border, width: 1.5 })
  cy += 18

  // 分段明细（导出模式展开全部中间站）
  const segments = buildLegSegments(route, originLabel, destLabel)
  segments.forEach((segment, index) => {
    if (index > 0) {
      ops.push({ type: 'line', x1: INNER_X, y1: cy + 11, x2: INNER_X + INNER_W, y2: cy + 11, color: SHARE_C.border, width: 1.2 })
      cy += 24
    }
    const leg = legs[index] || { kind: segment.kind }
    const title = segment.title === 'LINE' ? segment.lineName : segmentTitleText(segment.title)
    ops.push({ type: 'dot', x: INNER_X + 5, y: cy + 15, r: 5, color: legColorHex(leg) })
    const cx = INNER_X + 24
    const cw = INNER_W - 24

    const titleLines = shareWrapText(title, cw, 19, 700)
    titleLines.forEach((line, i) => {
      ops.push({ type: 'text', text: line, x: cx, y: cy + i * 28 + 14, size: 19, weight: 700, color: SHARE_C.text })
    })
    cy += titleLines.length * 28

    const ftLines = shareWrapText(`${segment.from} → ${segment.to}`, cw, 16, 400)
    ftLines.forEach((line, i) => {
      ops.push({ type: 'text', text: line, x: cx, y: cy + i * 23 + 12, size: 16, weight: 400, color: SHARE_C.text })
    })
    cy += ftLines.length * 23

    const meta = buildSegmentMeta(segment)
    if (meta.length > 0) {
      const lines = shareWrapText(meta.join(' · '), cw, 15, 400)
      lines.forEach((line, i) => {
        ops.push({ type: 'text', text: line, x: cx, y: cy + i * 22 + 11, size: 15, weight: 400, color: SHARE_C.muted })
      })
      cy += lines.length * 22
    }
    if (segment.viaStops.length > 0) {
      const lines = shareWrapText(segment.viaStops.join(' → '), cw, 14.5, 400)
      lines.forEach((line, i) => {
        ops.push({ type: 'text', text: line, x: cx, y: cy + i * 21 + 11, size: 14.5, weight: 400, color: SHARE_C.faint })
      })
      cy += lines.length * 21
    }
    cy += 14
  })

  const cardBottom = cy + CARD_PAD - 2
  const cardH = cardBottom - cardY
  ops.splice(cardBgIndex, 0, {
    type: 'rect',
    x: CARD_X,
    y: cardY,
    w: CARD_W,
    h: cardH,
    r: 20,
    fill: SHARE_C.card,
    stroke: SHARE_C.border,
    strokeWidth: 1.5,
  })

  const footY = cardBottom + 28
  ops.push({
    type: 'text',
    text: `由「一趟」生成 · ${dateText}`,
    x: W / 2,
    y: footY,
    size: 14,
    weight: 500,
    color: SHARE_C.faint,
    align: 'center',
  })
  return { ops, width: W, height: footY + 26 }
}

function drawShareBadgeIcon(ctx, icon, left, cy, color) {
  ctx.save()
  ctx.strokeStyle = color
  ctx.fillStyle = color
  ctx.lineWidth = 1.6
  ctx.lineCap = 'round'
  ctx.lineJoin = 'round'
  ctx.beginPath()
  if (icon === 'rail') {
    roundRectPath(ctx, left + 1, cy - 6.5, 12, 9.5, 2.5)
    ctx.stroke()
    ctx.beginPath()
    ctx.arc(left + 4.4, cy - 2, 1.1, 0, Math.PI * 2)
    ctx.fill()
    ctx.beginPath()
    ctx.arc(left + 9.6, cy - 2, 1.1, 0, Math.PI * 2)
    ctx.fill()
    ctx.beginPath()
    ctx.moveTo(left + 4.6, cy + 3.4)
    ctx.lineTo(left + 3.2, cy + 6.2)
    ctx.moveTo(left + 9.4, cy + 3.4)
    ctx.lineTo(left + 10.8, cy + 6.2)
    ctx.stroke()
  } else if (icon === 'bus') {
    roundRectPath(ctx, left + 1, cy - 6.5, 12, 10, 2.2)
    ctx.stroke()
    ctx.beginPath()
    ctx.moveTo(left + 1.5, cy - 2.2)
    ctx.lineTo(left + 12.5, cy - 2.2)
    ctx.stroke()
    ctx.beginPath()
    ctx.arc(left + 4.6, cy + 1.8, 1.1, 0, Math.PI * 2)
    ctx.fill()
    ctx.beginPath()
    ctx.arc(left + 9.4, cy + 1.8, 1.1, 0, Math.PI * 2)
    ctx.fill()
    ctx.beginPath()
    ctx.moveTo(left + 4.8, cy + 3.9)
    ctx.lineTo(left + 3.9, cy + 6.2)
    ctx.moveTo(left + 9.2, cy + 3.9)
    ctx.lineTo(left + 10.1, cy + 6.2)
    ctx.stroke()
  } else {
    ctx.arc(left + 7.4, cy - 5, 1.7, 0, Math.PI * 2)
    ctx.fill()
    ctx.beginPath()
    ctx.moveTo(left + 6.6, cy - 2.2)
    ctx.lineTo(left + 5.4, cy + 2.2)
    ctx.lineTo(left + 7.4, cy + 6.4)
    ctx.moveTo(left + 5.4, cy + 2.2)
    ctx.lineTo(left + 9.8, cy + 1.2)
    ctx.stroke()
  }
  ctx.restore()
}

function executeShareOps(ctx, ops) {
  for (const op of ops) {
    if (op.type === 'rect') {
      roundRectPath(ctx, op.x, op.y, op.w, op.h, op.r || 0)
      ctx.fillStyle = op.fill
      ctx.fill()
      if (op.stroke) {
        ctx.strokeStyle = op.stroke
        ctx.lineWidth = op.strokeWidth || 1
        ctx.stroke()
      }
    } else if (op.type === 'text') {
      ctx.font = `${op.weight || 400} ${op.size}px ${SHARE_FONT}`
      ctx.fillStyle = op.color
      ctx.textAlign = op.align || 'left'
      ctx.textBaseline = 'middle'
      ctx.fillText(op.text, op.x, op.y)
    } else if (op.type === 'line') {
      ctx.beginPath()
      ctx.moveTo(op.x1, op.y1)
      ctx.lineTo(op.x2, op.y2)
      ctx.strokeStyle = op.color
      ctx.lineWidth = op.width || 1
      ctx.stroke()
    } else if (op.type === 'dot') {
      ctx.beginPath()
      ctx.arc(op.x, op.y, op.r, 0, Math.PI * 2)
      ctx.fillStyle = op.color
      ctx.fill()
    } else if (op.type === 'bar') {
      ctx.save()
      roundRectPath(ctx, op.x, op.y, op.w, op.h, op.h / 2)
      ctx.clip()
      ctx.fillStyle = SHARE_C.surface2
      ctx.fillRect(op.x, op.y, op.w, op.h)
      let cursor = op.x
      for (const seg of op.segments) {
        const sw = seg.frac * op.w
        ctx.fillStyle = seg.color
        ctx.fillRect(cursor, op.y, sw + 0.6, op.h)
        cursor += sw
      }
      ctx.restore()
    } else if (op.type === 'badge') {
      roundRectPath(ctx, op.x, op.y - 14, op.w, 28, 6)
      ctx.fillStyle = op.bg
      ctx.fill()
      drawShareBadgeIcon(ctx, op.icon, op.x + 10, op.y, op.color)
      ctx.font = `600 16px ${SHARE_FONT}`
      ctx.fillStyle = op.color
      ctx.textAlign = 'left'
      ctx.textBaseline = 'middle'
      ctx.fillText(op.label, op.x + 10 + 14 + 5, op.y)
    }
  }
}

async function buildShareBlob(scored, originLabel, destLabel) {
  const layout = buildShareOps(scored, originLabel, destLabel)
  const scale = 2
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(layout.width * scale)
  canvas.height = Math.round(layout.height * scale)
  const ctx = canvas.getContext('2d')
  if (!ctx) return null
  ctx.scale(scale, scale)
  ctx.fillStyle = SHARE_C.bg
  ctx.fillRect(0, 0, layout.width, layout.height)
  executeShareOps(ctx, layout.ops)
  return await new Promise((resolve) => {
    try {
      canvas.toBlob((blob) => resolve(blob || null), 'image/png')
    } catch (e) {
      resolve(null)
    }
  })
}

function setShareLoading(on) {
  const el = document.getElementById('shareLoading')
  if (el) el.classList.toggle('hidden', !on)
}

function openSharePreview(blob, filename) {
  const url = URL.createObjectURL(blob)
  const ov = document.createElement('div')
  ov.className = 'overlay'
  ov.innerHTML =
    `<div class="dialog" role="dialog" aria-modal="true">` +
      `<h2 class="dialog-title">分享图片</h2>` +
      `<img src="${url}" alt="路线分享图" style="width:100%;max-height:62dvh;object-fit:contain;border-radius:12px;border:1px solid var(--border);background:#F5F6F8;display:block">` +
      `<p class="dialog-note">长按图片保存或转发；也可以点击「保存图片」下载到本机。</p>` +
      `<div class="dialog-actions">` +
        `<button type="button" class="text-btn" data-a="close">关闭</button>` +
        `<a class="text-btn" href="${url}" download="${esc(filename)}" style="font-weight:650;color:var(--primary)">保存图片</a>` +
      `</div>` +
    `</div>`
  const close = openOverlay(ov, {
    backdropClose: true,
    onClose: () => setTimeout(() => { try { URL.revokeObjectURL(url) } catch (e) { /* ignore */ } }, 800),
  })
  ov.querySelector('[data-a="close"]').addEventListener('click', close)
}

let sharingRoute = false
async function shareScoredRoute(scored) {
  if (sharingRoute || !scored) return
  sharingRoute = true
  setShareLoading(true)
  try {
    const originLabel = placeLabel(state.planView.origin, '起点')
    const destLabel = placeLabel(state.planView.destination, '终点')
    const blob = await buildShareBlob(scored, originLabel, destLabel)
    if (!blob) {
      toast('生成分享图片失败')
      return
    }
    const filename = `yitang_route_${timestampForName()}.png`
    const file = typeof File === 'function' ? new File([blob], filename, { type: 'image/png' }) : null
    if (file && navigator.share && typeof navigator.canShare === 'function') {
      let can = false
      try {
        can = navigator.canShare({ files: [file] })
      } catch (e) {
        can = false
      }
      if (can) {
        try {
          await navigator.share({
            files: [file],
            title: '分享路线',
            text: `${originLabel} → ${destLabel}`,
          })
          return
        } catch (err) {
          if (err && err.name === 'AbortError') return
          // 系统分享失败（例如非用户手势限制）：回退为预览 + 保存图片
        }
      }
    }
    openSharePreview(blob, filename)
  } catch (e) {
    console.error('生成分享图片失败', e)
    toast('生成分享图片失败')
  } finally {
    sharingRoute = false
    setShareLoading(false)
  }
}
