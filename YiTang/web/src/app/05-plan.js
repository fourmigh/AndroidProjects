// ---------------------------------------------------------------------------
// 规划流程、结果缓存与路线数据整理
// ---------------------------------------------------------------------------

function emptyPlanView() {
  return {
    status: 'idle',
    origin: null,
    destination: null,
    settings: null,
    result: null,
    fromCache: false,
    cacheEntryId: null,
    error: '',
    errorInfo: '',
    errorKind: '',
    source: 'home',
  }
}

function resetRoutesUi() {
  state.routesUi = { selectedKey: null, expandedKey: null, directOnly: false, viaOpen: new Set() }
}

function cancelPlan() {
  planSeq += 1
}

function placeLabel(place, fallback) {
  return place && place.name ? place.name : fallback
}

function ensureRouteComputed(route) {
  if (!route || typeof route !== 'object') return route
  if (!Array.isArray(route.legs)) route.legs = []
  let walk = 0
  let ride = 0
  let board = 0
  let hasMetro = false
  let hasBus = false
  let hasTrain = false
  for (const leg of route.legs) {
    if (!leg || typeof leg !== 'object') continue
    const dist = Number(leg.distanceM) || 0
    if (leg.kind === 'WALK') walk += dist
    else if (leg.kind === 'RIDE') ride += dist
    else if (leg.kind === 'TRANSIT') {
      board += 1
      if (leg.vehicle === 'METRO') hasMetro = true
      else hasBus = true
    } else if (leg.kind === 'TRAIN') {
      board += 1
      hasTrain = true
    }
  }
  route.walkDistanceM = walk
  route.rideDistanceM = ride
  route.transfers = board <= 1 ? 0 : board - 1
  route.boardCount = board
  route.hasMetro = hasMetro
  route.hasBus = hasBus
  route.hasTrain = hasTrain
  return route
}

function hydrateResult(result) {
  if (!result || typeof result !== 'object') return result
  if (!Array.isArray(result.routes)) result.routes = []
  for (const scored of result.routes) {
    if (!scored || typeof scored !== 'object') continue
    ensureRouteComputed(scored.route)
    if (!Array.isArray(scored.tags)) scored.tags = []
  }
  return result
}

/** 与 shared 的 Scorer.dedupeKey 保持一致。 */
function routeDedupeKey(route) {
  if (!route || !Array.isArray(route.legs)) return ''
  let out = ''
  for (const leg of route.legs) {
    if (!leg) continue
    if (leg.kind === 'TRANSIT') {
      out += `T${leg.lineId || ''}:${leg.from && leg.from.id ? leg.from.id : ''}-${leg.to && leg.to.id ? leg.to.id : ''}`
    } else if (leg.kind === 'TRAIN') {
      out += `R${leg.tripNo || ''}`
    } else if (leg.kind === 'TAXI') {
      out += `X${Math.floor((Number(leg.distanceM) || 0) / 50)}`
    } else {
      out += `${leg.kind === 'RIDE' ? 'B' : 'W'}:${Math.floor((Number(leg.distanceM) || 0) / 50)}`
    }
    out += '|'
  }
  return out
}

function routesSelection(scoredRoutes) {
  const entries = Array.isArray(scoredRoutes) ? scoredRoutes : []
  const direct = entries.filter((s) => Array.isArray(s.tags) && s.tags.includes('DIRECT'))
  const hasDirect = direct.length > 0
  const directOnly = !!(state.routesUi.directOnly && hasDirect)
  const visible = directOnly ? direct : entries
  let resolvedKey = state.routesUi.selectedKey
  if (!resolvedKey || !visible.some((s) => routeDedupeKey(s.route) === resolvedKey)) {
    resolvedKey = visible.length > 0 ? routeDedupeKey(visible[0].route) : null
  }
  const selected = visible.find((s) => routeDedupeKey(s.route) === resolvedKey) || visible[0] || null
  return { direct, hasDirect, directOnly, visible, resolvedKey, selected }
}

function resolvedSelectedScored() {
  const pv = state.planView
  if (pv.status !== 'success' || !pv.result || !Array.isArray(pv.result.routes)) return null
  return routesSelection(pv.result.routes).selected
}

function resolvedSelectedRoute() {
  const selected = resolvedSelectedScored()
  return selected ? selected.route : null
}

// ---------------------------------------------------------------------------
// 缓存匹配 / 写入 / 删除（最终结果缓存，localStorage）
// ---------------------------------------------------------------------------

function findCacheIndex(origin, destination, settings, radiusM) {
  let best = -1
  let bestScore = Infinity
  for (let i = 0; i < state.cacheEntries.length; i++) {
    const entry = state.cacheEntries[i]
    if (!entry || !settingsEqual(entry.settings, settings)) continue
    const dOrigin = haversineMeters(entry.origin, origin)
    const dDest = haversineMeters(entry.destination, destination)
    if (dOrigin > radiusM || dDest > radiusM) continue
    const score = dOrigin + dDest
    if (score < bestScore) {
      bestScore = score
      best = i
    }
  }
  return best
}

function findCacheEntry(origin, destination, settings, radiusM) {
  const idx = findCacheIndex(origin, destination, settings, radiusM)
  return idx >= 0 ? state.cacheEntries[idx] : null
}

function deleteCacheEntry(id) {
  const idx = state.cacheEntries.findIndex((e) => e.id === id)
  if (idx < 0) return false
  state.cacheEntries.splice(idx, 1)
  if (state.planView.cacheEntryId === id) {
    state.planView.cacheEntryId = null
    if (state.planView.fromCache) state.planView.fromCache = false
  }
  persistCacheEntries()
  return true
}

function snapshotPlace(place) {
  const clean = sanitizePlace(place)
  if (clean) return clean
  return {
    name: place && place.name ? String(place.name) : '',
    lng: Number(place && place.lng),
    lat: Number(place && place.lat),
    cityCode: (place && place.cityCode) || state.city.code || DEFAULT_CITY.code,
  }
}

function sameTripWithinRadius(a, b, radiusM) {
  return haversineMeters(a.origin, b.origin) <= radiusM &&
    haversineMeters(a.destination, b.destination) <= radiusM
}

async function startPlan(origin, destination, rawSettings, options = {}) {
  if (!state.key) {
    openGate({ editing: false })
    return
  }
  const settings = sanitizeRideSettings(rawSettings || state.settings)
  const cs = state.cacheSettings
  const radiusM = cs.matchRadiusEnabled ? cs.matchRadiusM : 0
  const source = options.source || 'home'
  const forceRefresh = !!options.forceRefresh
  const seq = ++planSeq

  const minTripM = cs.minTripEnabled ? cs.minTripM : 0
  if (minTripM > 0 && haversineMeters(origin, destination) < minTripM) {
    state.planView = Object.assign(emptyPlanView(), {
      status: 'error',
      origin: snapshotPlace(origin),
      destination: snapshotPlace(destination),
      settings,
      error: `起点和终点距离不到 ${minTripM} 米，直接步行即可`,
      errorKind: 'TOO_CLOSE',
      source,
    })
    resetRoutesUi()
    state.view = 'routes'
    window.scrollTo(0, 0)
    render()
    return
  }

  if (!forceRefresh && cs.cacheEnabled) {
    const cached = findCacheEntry(origin, destination, settings, radiusM)
    if (cached) {
      state.planView = Object.assign(emptyPlanView(), {
        status: 'success',
        origin: snapshotPlace(cached.origin),
        destination: snapshotPlace(cached.destination),
        settings,
        result: hydrateResult(cached.result),
        fromCache: true,
        cacheEntryId: cached.id,
        source,
      })
      resetRoutesUi()
      state.view = 'routes'
      window.scrollTo(0, 0)
      render()
      return
    }
  }

  const requestOrigin = snapshotPlace(origin)
  const requestDest = snapshotPlace(destination)
  state.planView = Object.assign(emptyPlanView(), {
    status: 'loading',
    origin: requestOrigin,
    destination: requestDest,
    settings,
    source,
  })
  resetRoutesUi()
  state.view = 'routes'
  window.scrollTo(0, 0)
  render()

  let raw
  try {
    raw = await sharedApi.plan(JSON.stringify({
      webKey: state.key,
      origin: requestPlace(origin),
      destination: requestPlace(destination),
      settings: Object.assign({}, settings, { transportMode: 'ALL' }),
    }))
  } catch (e) {
    const message = e && e.message ? String(e.message) : '规划异常'
    raw = JSON.stringify({ ok: false, error: message, info: message, infocode: '-1', kind: 'OTHER' })
  }
  if (seq !== planSeq) return

  let resp
  try {
    resp = JSON.parse(raw)
  } catch (e) {
    resp = { ok: false, error: '接口返回异常', info: 'MALFORMED_BODY', infocode: '-1', kind: 'MALFORMED' }
  }
  if (!resp || !resp.ok) {
    const info = resp && (resp.info || resp.error) ? String(resp.info || resp.error) : ''
    state.planView = Object.assign(emptyPlanView(), {
      status: 'error',
      origin: requestOrigin,
      destination: requestDest,
      settings,
      error: friendlyPlanError(resp || {}),
      errorInfo: info,
      errorKind: (resp && resp.kind) || 'OTHER',
      source,
    })
    window.scrollTo(0, 0)
    render()
    return
  }

  const result = hydrateResult(resp.result)
  let cacheEntryId = null
  if (cs.cacheEnabled) {
    if (forceRefresh) {
      // 刷新成功才清理同起终点的旧缓存（不区分参数）
      state.cacheEntries = state.cacheEntries.filter((entry) => !sameTripWithinRadius(
        { origin: entry.origin, destination: entry.destination },
        { origin: requestOrigin, destination: requestDest },
        radiusM,
      ))
    }
    const entry = {
      id: uuid(),
      origin: requestOrigin,
      destination: requestDest,
      settings: Object.assign({}, settings, { transportMode: 'ALL' }),
      result,
      createdAtMs: Date.now(),
    }
    if (!forceRefresh) {
      // put 语义：同参数且在半径内已有旧条目时原位替换，否则追加
      const idx = findCacheIndex(requestOrigin, requestDest, settings, radiusM)
      if (idx >= 0) state.cacheEntries[idx] = entry
      else state.cacheEntries.push(entry)
    } else {
      state.cacheEntries.push(entry)
    }
    cacheEntryId = entry.id
    persistCacheEntries()
  }

  state.planView = Object.assign(emptyPlanView(), {
    status: 'success',
    origin: requestOrigin,
    destination: requestDest,
    settings,
    result,
    fromCache: false,
    cacheEntryId,
    source,
  })
  window.scrollTo(0, 0)
  render()
}

// ---------------------------------------------------------------------------
// 线路胶囊 / 分段明细（与 Android RouteVisuals、RouteLegDetails 对齐）
// ---------------------------------------------------------------------------

function stripLineDirection(raw) {
  const text = String(raw || '')
  let cut = text.length
  const a = text.indexOf('(')
  const b = text.indexOf('（')
  if (a >= 0) cut = Math.min(cut, a)
  if (b >= 0) cut = Math.min(cut, b)
  return text.slice(0, cut).trim()
}

function shortMetroLine(name) {
  let text = name
  if (text.startsWith('轨道交通')) text = text.slice(4)
  if (text.startsWith('地铁')) text = text.slice(2)
  text = text.replaceAll('号线', '')
  return text.trim()
}

function shortBusLine(name) {
  let text = name.startsWith('公交') ? name.slice(2).trim() : name.trim()
  const idx = text.indexOf('路')
  if (idx < 0) return text
  return (text.slice(0, idx) + text.slice(idx + 1)).trim()
}

function routeLineBadges(route) {
  const seen = new Set()
  const out = []
  const add = (kind, line) => {
    const k = `${kind}|${line}`
    if (seen.has(k)) return
    seen.add(k)
    out.push({ kind, line })
  }
  for (const leg of (route.legs || [])) {
    if (!leg) continue
    if (leg.kind === 'TRANSIT') {
      const name = stripLineDirection(leg.lineName)
      if (leg.vehicle === 'METRO') add('METRO', shortMetroLine(name))
      else add('BUS', shortBusLine(name))
    } else if (leg.kind === 'TRAIN') {
      add('TRAIN', String(leg.tripNo || '').trim())
    }
  }
  if (out.length === 0) out.push({ kind: 'WALK', line: '' })
  return out
}

function lineBadgeHtml(badge) {
  const styleMap = {
    METRO: { color: '#1F6FEB', bg: 'rgba(31,111,235,0.12)', icon: GL.rail, fallback: '地铁' },
    BUS: { color: '#D1242F', bg: 'rgba(209,36,47,0.12)', icon: GL.bus, fallback: '公交' },
    TRAIN: { color: '#8250DF', bg: 'rgba(130,80,223,0.12)', icon: GL.rail, fallback: '火车' },
    WALK: { color: '#5A6570', bg: 'rgba(90,101,112,0.14)', icon: GL.walk, fallback: '步行' },
  }
  const s = styleMap[badge.kind] || styleMap.WALK
  const label = badge.kind === 'WALK' ? '步行' : (badge.line || s.fallback)
  return (
    `<span class="badge" style="color:${s.color};background:${s.bg}">` +
      s.icon +
      `<span>${esc(label)}</span>` +
    `</span>`
  )
}

function stopName(stop) {
  return stop && typeof stop.name === 'string' ? stop.name : ''
}

function stationLabel(stop, entrance) {
  const name = stopName(stop)
  const entranceName = entrance && typeof entrance.name === 'string' ? entrance.name : ''
  if (!name) return entranceName
  if (!entranceName) return name
  return `${name} ${entranceName}`
}

function joinNameTime(name, time) {
  const n = String(name || '')
  const t = String(time || '')
  if (!n) return t
  if (!t) return n
  return `${n} ${t}`
}

function legStationCount(leg) {
  const via = Array.isArray(leg.viaStops) ? leg.viaStops : []
  if (via.length > 0) return via.length + 1
  return (Number(leg.viaNum) || 0) + 1
}

function buildLegSegments(route, originLabel, destLabel) {
  const legs = Array.isArray(route.legs) ? route.legs : []
  return legs.map((leg, index) => {
    if (!leg) return null
    if (leg.kind === 'TRANSIT') {
      const via = Array.isArray(leg.viaStops) ? leg.viaStops : []
      return {
        kind: leg.kind,
        title: 'LINE',
        lineName: stripLineDirection(leg.lineName) || String(leg.lineName || ''),
        from: stationLabel(leg.from, leg.boardingEntrance),
        to: stationLabel(leg.to, leg.alightingExit),
        distanceM: Number(leg.distanceM) || 0,
        durationS: Number(leg.durationS) || 0,
        stationCount: legStationCount(leg),
        firstTrain: String(leg.firstTrainTime || ''),
        lastTrain: String(leg.lastTrainTime || ''),
        fareYuan: null,
        viaStops: via.map((s) => stopName(s)).filter(Boolean),
        isTransferWalk: false,
      }
    }
    if (leg.kind === 'TRAIN') {
      const spaces = Array.isArray(leg.spaces) ? leg.spaces : []
      return {
        kind: leg.kind,
        title: 'LINE',
        lineName: String(leg.tripNo || ''),
        from: joinNameTime(stopName(leg.from), leg.departTime),
        to: joinNameTime(stopName(leg.to), leg.arriveTime),
        distanceM: Number(leg.distanceM) || 0,
        durationS: Number(leg.durationS) || 0,
        stationCount: 0,
        firstTrain: '',
        lastTrain: '',
        fareYuan: spaces.length > 0 ? (Number(spaces[0].priceYuan) || 0) : null,
        viaStops: [],
        isTransferWalk: false,
      }
    }
    if (leg.kind === 'TAXI') {
      return {
        kind: leg.kind,
        title: 'TAXI',
        lineName: '',
        from: stopName(leg.from),
        to: stopName(leg.to),
        distanceM: Number(leg.distanceM) || 0,
        durationS: Number(leg.durationS) || 0,
        stationCount: 0,
        firstTrain: '',
        lastTrain: '',
        fareYuan: Number(leg.fareYuan) || 0,
        viaStops: [],
        isTransferWalk: false,
      }
    }
    // 步行 / 骑行：按相邻乘车段补全起终点名称
    let prevTransit = null
    for (let i = index - 1; i >= 0; i--) {
      if (legs[i] && legs[i].kind === 'TRANSIT') { prevTransit = legs[i]; break }
    }
    let nextTransit = null
    for (let i = index + 1; i < legs.length; i++) {
      if (legs[i] && legs[i].kind === 'TRANSIT') { nextTransit = legs[i]; break }
    }
    const isTransfer = leg.kind === 'WALK' && !!prevTransit && !!nextTransit
    let from
    if (leg.kind === 'RIDE' && stopName(leg.from)) from = stopName(leg.from)
    else if (prevTransit) from = stationLabel(prevTransit.to, prevTransit.alightingExit)
    else from = originLabel
    let to
    if (leg.kind === 'RIDE' && stopName(leg.to)) to = stopName(leg.to)
    else if (nextTransit) to = stationLabel(nextTransit.from, nextTransit.boardingEntrance)
    else to = destLabel
    return {
      kind: leg.kind,
      title: leg.kind === 'RIDE' ? 'RIDE' : (isTransfer ? 'TRANSFER' : 'WALK'),
      lineName: '',
      from,
      to,
      distanceM: Number(leg.distanceM) || 0,
      durationS: Number(leg.durationS) || 0,
      stationCount: 0,
      firstTrain: '',
      lastTrain: '',
      fareYuan: null,
      viaStops: [],
      isTransferWalk: isTransfer,
    }
  }).filter(Boolean)
}

function legBoundaryPoint(route, index) {
  const legs = Array.isArray(route.legs) ? route.legs : []
  if (index < 0 || index >= legs.length - 1) return null
  const prev = legs[index]
  const next = legs[index + 1]
  if (!prev || !next) return null
  const prevLoc = prev.kind === 'TRANSIT'
    ? ((prev.alightingExit && prev.alightingExit.location) || (prev.to && prev.to.location))
    : (prev.to && prev.to.location)
  const nextLoc = next.kind === 'TRANSIT'
    ? ((next.boardingEntrance && next.boardingEntrance.location) || (next.from && next.from.location))
    : (next.from && next.from.location)
  const location = plottable(prevLoc) ? prevLoc : (plottable(nextLoc) ? nextLoc : null)
  if (!location) return null
  const name = stopName(prev.to) || stopName(next.from)
  return { name, location }
}

function segmentTitleText(title) {
  if (title === 'LINE') return ''
  if (title === 'WALK') return '步行'
  if (title === 'RIDE') return '骑行'
  if (title === 'TRANSFER') return '站内换乘'
  if (title === 'TAXI') return '打车'
  return ''
}

function buildSegmentMeta(segment) {
  const out = []
  if (segment.title === 'LINE') {
    if (segment.stationCount > 0) out.push(`乘 ${segment.stationCount} 站`)
    if (segment.firstTrain) out.push(`首班 ${formatHhmm(segment.firstTrain)}`)
    if (segment.lastTrain) out.push(`末班 ${formatHhmm(segment.lastTrain)}`)
    if (segment.durationS > 0 && segment.stationCount === 0) out.push(`约 ${durationText(segment.durationS)}`)
    if (segment.fareYuan != null) out.push(`¥${formatFare(segment.fareYuan)}`)
  } else if (segment.title === 'TAXI') {
    if (segment.fareYuan != null) out.push(`¥${formatFare(segment.fareYuan)}`)
    if (segment.durationS > 0) out.push(`约 ${durationText(segment.durationS)}`)
  } else {
    if (segment.distanceM > 0) out.push(distanceText(segment.distanceM))
    if (segment.durationS > 0) out.push(`约 ${durationText(segment.durationS)}`)
    if (segment.fareYuan != null) out.push(`¥${formatFare(segment.fareYuan)}`)
  }
  return out
}
