// ---------------------------------------------------------------------------
// 路线结果页渲染与交互
// ---------------------------------------------------------------------------

function renderLegDetailsHtml(route, originLabel, destLabel, routeKey) {
  const segments = buildLegSegments(route, originLabel, destLabel)
  const legs = Array.isArray(route.legs) ? route.legs : []
  const viaOpen = state.routesUi.viaOpen instanceof Set ? state.routesUi.viaOpen : new Set()
  let html = ''
  segments.forEach((segment, index) => {
    if (index > 0) {
      let boundary = legBoundaryPoint(route, index - 1)
      if (boundary) {
        const label = segments[index - 1].to || segment.from
        if (label) boundary = { name: label, location: boundary.location }
      }
      if (boundary) {
        html +=
          `<div class="leg-divider">` +
            `<button type="button" class="seg-map-btn" data-action="open-seg-map" data-index="${index - 1}" aria-label="查看地图" title="查看地图">${GL.pin}</button>` +
          `</div>`
      } else {
        html += `<div class="leg-divider"></div>`
      }
    }
    const leg = legs[index] || { kind: segment.kind }
    const title = segment.title === 'LINE' ? segment.lineName : segmentTitleText(segment.title)
    const meta = buildSegmentMeta(segment)
    const viaKey = `${routeKey}|${index}`
    const viaVisible = segment.viaStops.length > 0 && viaOpen.has(viaKey)
    html +=
      `<div class="leg-row">` +
        `<span class="leg-dot" style="background:${legColorHex(leg)}"></span>` +
        `<div class="leg-main">` +
          `<div class="leg-top">` +
            `<span class="leg-title">${esc(title)}</span>` +
            (segment.viaStops.length > 0
              ? `<button type="button" class="via-btn" data-action="toggle-via" data-route-key="${esc(routeKey)}" data-index="${index}">${viaVisible ? '收起中间站' : `中间站 ${segment.viaStops.length}`}</button>`
              : '') +
          `</div>` +
          `<div class="leg-fromto">${esc(segment.from)} → ${esc(segment.to)}</div>` +
          (meta.length > 0 ? `<div class="leg-meta">${esc(meta.join(' · '))}</div>` : '') +
          (viaVisible ? `<div class="via-list">${esc(segment.viaStops.join(' → '))}</div>` : '') +
        `</div>` +
      `</div>`
  })
  return html
}

function renderRouteCard(scored, routeKey, selected, expanded, originLabel, destLabel) {
  const route = scored.route || {}
  ensureRouteComputed(route)
  const tagRank = (tag) => {
    const idx = TAG_ORDER.indexOf(tag)
    return idx < 0 ? 99 : idx
  }
  const tags = Array.isArray(scored.tags) ? scored.tags.slice().sort((a, b) => tagRank(a) - tagRank(b)) : []
  const badges = routeLineBadges(route).map(lineBadgeHtml).join('')
  const bar = (Array.isArray(route.legs) ? route.legs : []).map((leg) => {
    const weight = Math.max(30, Number(leg && leg.durationS) || 0)
    return `<span style="flex:${weight} 1 0%;background:${legColorHex(leg)}"></span>`
  }).join('')
  const tagsHtml = tags.length > 0
    ? `<div class="tag-row">` + tags.map((tag) =>
        `<span class="tag-chip ${tag === 'RECOMMENDED' ? 'highlight' : ''} ${tag === 'HAS_TAXI' ? 'warn' : ''}">${esc(tagText(tag))}</span>`
      ).join('') + `</div>`
    : ''
  const metaText = `步行 ${distanceText(route.walkDistanceM)}` +
    (route.rideDistanceM > 0 ? ` · 骑行 ${distanceText(route.rideDistanceM)}` : '') +
    ` · ${route.boardCount} 段乘车`
  const detailsHtml = expanded
    ? `<div class="route-details">${renderLegDetailsHtml(route, originLabel, destLabel, routeKey)}</div>`
    : ''

  return (
    `<div class="route-card ${selected ? 'selected' : ''}" data-action="route-card" data-card-key="${esc(routeKey)}">` +
      `<div class="route-head-row">` +
        `<div class="route-head-left">` +
          `<span class="route-duration">${esc(durationText(route.durationS))}</span>` +
          `<span class="route-transfers">${esc(transfersText(route.transfers))}</span>` +
        `</div>` +
        `<div class="badge-slot" data-badge-slot><div class="badges">${badges}</div></div>` +
        `<div class="route-fare">${esc(`¥${formatFare(route.fareYuan)}`)}</div>` +
      `</div>` +
      `<div class="badges-below hidden" data-badge-below></div>` +
      tagsHtml +
      `<div class="segment-bar">${bar}</div>` +
      `<div class="route-meta"><span>${esc(metaText)}</span></div>` +
      detailsHtml +
      `<div class="route-expand-row">${expanded ? '▾ 收起' : '▸ 详情'}</div>` +
    `</div>`
  )
}

function layoutRouteBadges() {
  const cards = document.querySelectorAll('.route-card')
  cards.forEach((card) => {
    const slot = card.querySelector('[data-badge-slot]')
    const below = card.querySelector('[data-badge-below]')
    if (!slot || !below) return
    const badges = slot.querySelector('.badges') || below.querySelector('.badges')
    if (!badges) return
    const kids = Array.from(badges.children)
    let need = 0
    kids.forEach((el, i) => {
      need += el.getBoundingClientRect().width + (i > 0 ? 6 : 0)
    })
    const available = slot.getBoundingClientRect().width
    if (need > available + 0.5) {
      // 首行放不下：整组换到下一行，并在下一行内部继续折行
      if (badges.parentElement !== below) below.appendChild(badges)
      badges.classList.add('wrap')
      below.classList.remove('hidden')
    } else {
      if (badges.parentElement !== slot) slot.appendChild(badges)
      badges.classList.remove('wrap')
      below.classList.add('hidden')
    }
  })
}

function renderRoutes() {
  const pv = state.planView
  const originLabel = placeLabel(pv.origin, '起点')
  const destLabel = placeLabel(pv.destination, '终点')

  let actions = ''
  let selection = null
  if (pv.status === 'success' && pv.result && Array.isArray(pv.result.routes)) {
    selection = routesSelection(pv.result.routes)
    if (selection.selected) {
      if (pv.cacheEntryId) {
        actions += `<button type="button" class="icon-btn" data-action="delete-route-cache" aria-label="删除" title="删除">${GL.trash}</button>`
      }
      actions += `<button type="button" class="icon-btn" data-action="refresh-route" aria-label="重新查询" title="重新查询">${GL.refresh}</button>`
      actions += `<button type="button" class="minimap-btn" data-action="open-full-map" aria-label="全屏查看地图" title="全屏查看地图"><canvas id="miniMap"></canvas></button>`
    }
  }

  let body = ''
  if (pv.status === 'idle') {
    body =
      `<main class="routes-body"><div class="routes-center">` +
        `<div>还没有方案，返回上一页发起查询</div>` +
      `</div></main>`
  } else if (pv.status === 'loading') {
    body =
      `<main class="routes-body"><div class="routes-center">` +
        `<div class="spinner"></div>` +
        `<div>正在规划…</div>` +
      `</div></main>`
  } else if (pv.status === 'error') {
    const canRetry = !!pv.errorInfo && !!pv.origin && !!pv.destination
    body =
      `<main class="routes-body"><div class="routes-center">` +
        `<div class="routes-error-message">${esc(pv.error || '规划失败')}</div>` +
        (pv.errorInfo ? `<div class="routes-error-info">错误码：${esc(pv.errorInfo)}</div>` : '') +
        (canRetry ? `<button type="button" class="outline-btn" data-action="routes-retry">重试</button>` : '') +
      `</div></main>`
  } else if (pv.status === 'success') {
    hydrateResult(pv.result)
    const entries = (pv.result && pv.result.routes) || []
    if (entries.length === 0) {
      body =
        `<main class="routes-body"><div class="routes-center">` +
          `<div>没有找到可行方案</div>` +
        `</div></main>`
    } else {
      const sel = selection || routesSelection(entries)
      let filterHtml = ''
      if (sel.hasDirect && entries.length > sel.direct.length) {
        filterHtml =
          `<div class="filter-row">` +
            `<button type="button" class="filter-chip ${sel.directOnly ? '' : 'active'}" data-action="filter-routes" data-direct="0">全部 ${entries.length}</button>` +
            `<button type="button" class="filter-chip ${sel.directOnly ? 'active' : ''}" data-action="filter-routes" data-direct="1">只看直达 ${sel.direct.length}</button>` +
          `</div>`
      }
      const cards = sel.visible.map((scored) => {
        const key = routeDedupeKey(scored.route)
        return renderRouteCard(
          scored,
          key,
          key === sel.resolvedKey,
          key === state.routesUi.expandedKey,
          originLabel,
          destLabel,
        )
      }).join('')
      body =
        `<main class="routes-body">` +
          `<div class="routes-caption">${esc(originLabel)} → ${esc(destLabel)}</div>` +
          (pv.fromCache ? `<div class="cache-hit-hint">使用缓存结果</div>` : '') +
          filterHtml +
          `<div class="route-list">${cards}</div>` +
        `</main>`
    }
  }

  return (
    `<header class="topbar routes-topbar"><div class="topbar-inner">` +
      `<button type="button" class="text-btn routes-back" data-action="routes-back">返回</button>` +
      `<div class="topbar-title">路线方案</div>` +
      `<div class="routes-actions">${actions}</div>` +
    `</div></header>` +
    body
  )
}

// ---------------------------------------------------------------------------
// 路线页操作
// ---------------------------------------------------------------------------

function routesBack() {
  cancelPlan()
  const backToCache = state.planView.source === 'cache'
  state.planView = emptyPlanView()
  resetRoutesUi()
  state.view = backToCache ? 'cache' : 'home'
  window.scrollTo(0, 0)
  render()
}

function requestRefreshRoute() {
  const pv = state.planView
  if (!pv.origin || !pv.destination) return
  confirmDialog({
    title: '重新查询',
    message: '将跳过缓存重新请求高德，会消耗接口配额，确定吗？',
    confirmText: '重新查询',
    onConfirm: () => {
      const latest = state.planView
      if (!latest.origin || !latest.destination) return
      startPlan(latest.origin, latest.destination, latest.settings || state.settings, {
        forceRefresh: true,
        source: latest.source || 'home',
      })
    },
  })
}

function requestDeleteRouteCache() {
  const id = state.planView.cacheEntryId
  if (!id) return
  confirmDialog({
    title: '删除',
    message: '确定删除当前路线的缓存记录吗？',
    confirmText: '删除',
    danger: true,
    onConfirm: () => {
      deleteCacheEntry(id)
      rerender(true)
      toast('已删除缓存记录')
    },
  })
}

function retryRoutePlan() {
  const pv = state.planView
  if (!pv.origin || !pv.destination) return
  startPlan(pv.origin, pv.destination, pv.settings || state.settings, {
    forceRefresh: true,
    source: pv.source || 'home',
  })
}

function switchRoutesFilter(directOnly) {
  state.routesUi.directOnly = !!directOnly
  rerender(true)
}

function toggleViaSegment(routeKey, index) {
  if (!(state.routesUi.viaOpen instanceof Set)) state.routesUi.viaOpen = new Set()
  const key = `${routeKey}|${index}`
  if (state.routesUi.viaOpen.has(key)) state.routesUi.viaOpen.delete(key)
  else state.routesUi.viaOpen.add(key)
  rerender(true)
}

function findRouteCardEl(key) {
  const cards = document.querySelectorAll('.route-card')
  for (const card of cards) {
    if (card.getAttribute('data-card-key') === key) return card
  }
  return null
}

function scrollToRouteCard(key) {
  const el = findRouteCardEl(key)
  if (!el) return
  const topbar = document.querySelector('.topbar')
  const topbarH = topbar ? topbar.getBoundingClientRect().height : 56
  const rect = el.getBoundingClientRect()
  if (rect.top < topbarH + 4 || rect.bottom > window.innerHeight - 12) {
    const y = window.scrollY + rect.top - topbarH - 8
    window.scrollTo({ top: Math.max(0, y), behavior: 'smooth' })
  }
}

function onRouteCardClick(key) {
  if (!key) return
  state.routesUi.selectedKey = key
  const nextExpanded = state.routesUi.expandedKey === key ? null : key
  state.routesUi.expandedKey = nextExpanded
  rerender(true)
  if (nextExpanded) requestAnimationFrame(() => scrollToRouteCard(key))
}

function showSegmentMap(index) {
  const route = resolvedSelectedRoute()
  if (!route) return
  const boundary = legBoundaryPoint(route, index)
  if (!boundary) return
  openPointMap(route, boundary)
}
