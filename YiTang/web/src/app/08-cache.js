// ---------------------------------------------------------------------------
// 缓存页：缓存设置 + 按骑行参数分组的缓存列表
// ---------------------------------------------------------------------------

function openCachePage() {
  state.view = 'cache'
  state.cacheUi.settingsKey = settingsKey(state.settings)
  window.scrollTo(0, 0)
  render()
}

function cacheBack() {
  state.view = 'home'
  window.scrollTo(0, 0)
  render()
}

function toggleCacheSettings() {
  cacheSettingsExpanded = !cacheSettingsExpanded
  rerender(true)
}

function changeCacheSetting(field, value) {
  const next = sanitizeCacheSettings(Object.assign({}, state.cacheSettings, { [field]: value }))
  const before = state.cacheSettings
  state.cacheSettings = next
  persistCacheSettings()
  if (before.cacheEnabled !== next.cacheEnabled ||
      before.minTripEnabled !== next.minTripEnabled ||
      before.minTripM !== next.minTripM ||
      before.matchRadiusEnabled !== next.matchRadiusEnabled ||
      before.matchRadiusM !== next.matchRadiusM) {
    rerender(true)
  }
}

function stepCacheSetting(field, delta) {
  const current = Number(state.cacheSettings[field]) || 0
  changeCacheSetting(field, current + Number(delta))
}

function openCacheSettingEdit(field) {
  const s = state.cacheSettings
  if (field === 'minTripM') {
    openNumberEdit({
      title: '太近不规划（米）',
      initial: String(s.minTripM),
      unit: '米',
      decimal: false,
      onConfirm: (v) => changeCacheSetting('minTripM', Math.round(v)),
    })
  } else if (field === 'matchRadiusM') {
    openNumberEdit({
      title: '匹配半径（米）',
      initial: String(s.matchRadiusM),
      unit: '米',
      decimal: false,
      onConfirm: (v) => changeCacheSetting('matchRadiusM', Math.round(v)),
    })
  }
}

function clearCacheConfirm() {
  if (state.cacheEntries.length === 0) return
  confirmDialog({
    title: '清空缓存',
    message: '确定清空所有缓存吗？',
    confirmText: '确定',
    danger: true,
    onConfirm: () => {
      state.cacheEntries = []
      persistCacheEntries()
      state.cacheUi.settingsKey = null
      if (state.planView.cacheEntryId) {
        state.planView.cacheEntryId = null
        if (state.planView.fromCache) state.planView.fromCache = false
      }
      rerender(true)
      toast('已清空缓存')
    },
  })
}

function settingsGroupList() {
  const groups = []
  const seen = new Set()
  for (const entry of state.cacheEntries) {
    const key = settingsKey(entry.settings)
    if (seen.has(key)) continue
    seen.add(key)
    groups.push(entry.settings)
  }
  const currentKey = settingsKey(state.settings)
  if (!seen.has(currentKey)) groups.unshift(state.settings)
  return groups
}

function switchCacheGroup(key) {
  state.cacheUi.settingsKey = key
  rerender(true)
}

function openCacheEntry(id) {
  const entry = state.cacheEntries.find((e) => e.id === id)
  if (!entry) return
  state.planView = Object.assign(emptyPlanView(), {
    status: 'success',
    origin: snapshotPlace(entry.origin),
    destination: snapshotPlace(entry.destination),
    settings: sanitizeRideSettings(entry.settings),
    result: hydrateResult(entry.result),
    fromCache: true,
    cacheEntryId: entry.id,
    source: 'cache',
  })
  resetRoutesUi()
  state.view = 'routes'
  window.scrollTo(0, 0)
  render()
}

function renderCacheSettingsCard() {
  const s = state.cacheSettings
  const chev = cacheSettingsExpanded ? '▾' : '▸'
  const summary = `${s.cacheEnabled ? '开' : '关'} · ${s.minTripM} 米 / ${s.matchRadiusM} 米`
  let body = ''
  if (cacheSettingsExpanded) {
    const minTripRow =
      `<div class="setting-row">` +
        `<div class="setting-head">` +
          `<div class="setting-label">太近不规划</div>` +
          `<button type="button" class="toggle-btn ${s.minTripEnabled ? 'on' : 'off'}" data-action="cache-toggle" data-field="minTripEnabled">${s.minTripEnabled ? '开' : '关'}</button>` +
        `</div>` +
        `<div class="setting-hint">${s.minTripEnabled
          ? `开：起终点距离小于 ${s.minTripM} 米直接提示步行，不规划`
          : '关：不限制距离，任何起终点都规划'}</div>` +
        `<div class="stepper">` +
          `<button type="button" class="step-btn" data-action="cache-step" data-field="minTripM" data-delta="-100" aria-label="减少">−</button>` +
          `<button type="button" class="step-input" data-action="cache-edit" data-field="minTripM">${s.minTripM}</button>` +
          `<button type="button" class="step-btn" data-action="cache-step" data-field="minTripM" data-delta="100" aria-label="增加">+</button>` +
          `<span class="step-unit">米</span>` +
        `</div>` +
      `</div>`
    const radiusRow =
      `<div class="setting-row">` +
        `<div class="setting-head">` +
          `<div class="setting-label">匹配半径</div>` +
          `<button type="button" class="toggle-btn ${s.matchRadiusEnabled ? 'on' : 'off'}" data-action="cache-toggle" data-field="matchRadiusEnabled">${s.matchRadiusEnabled ? '开' : '关'}</button>` +
        `</div>` +
        `<div class="setting-hint">${s.matchRadiusEnabled
          ? `开：新查询起点、终点分别距缓存 ≤ ${s.matchRadiusM} 米就复用`
          : '关：只有坐标完全相同才复用'}</div>` +
        `<div class="stepper">` +
          `<button type="button" class="step-btn" data-action="cache-step" data-field="matchRadiusM" data-delta="-100" aria-label="减少">−</button>` +
          `<button type="button" class="step-input" data-action="cache-edit" data-field="matchRadiusM">${s.matchRadiusM}</button>` +
          `<button type="button" class="step-btn" data-action="cache-step" data-field="matchRadiusM" data-delta="100" aria-label="增加">+</button>` +
          `<span class="step-unit">米</span>` +
        `</div>` +
      `</div>`
    body =
      `<div class="card-body">` +
        `<div class="setting-row">` +
          `<div class="setting-head">` +
            `<div class="setting-label">启用缓存</div>` +
            `<button type="button" class="toggle-btn ${s.cacheEnabled ? 'on' : 'off'}" data-action="cache-toggle" data-field="cacheEnabled">${s.cacheEnabled ? '开' : '关'}</button>` +
          `</div>` +
          `<div class="setting-hint">${s.cacheEnabled
            ? '开：起终点接近时直接复用缓存方案，不再请求高德'
            : '关：每次都重新请求，已有缓存仍可在下方查看'}</div>` +
        `</div>` +
        minTripRow +
        radiusRow +
        `<div class="setting-actions">` +
          `<button type="button" class="text-btn ${state.cacheEntries.length > 0 ? 'danger-btn' : ''}" data-action="cache-clear" ${state.cacheEntries.length > 0 ? '' : 'disabled'}>清空缓存</button>` +
          `<span class="cache-count">共 ${state.cacheEntries.length} 条</span>` +
        `</div>` +
      `</div>`
  }
  return (
    `<div class="card collapsible">` +
      `<button type="button" class="card-toggle" data-action="toggle-cache-settings" aria-expanded="${cacheSettingsExpanded}">` +
        `<span class="card-title">缓存设置</span>` +
        `<span class="card-summary">${esc(summary)}</span>` +
        `<span class="chev">${chev}</span>` +
      `</button>` +
      body +
    `</div>`
  )
}

function renderCache() {
  const entries = state.cacheEntries
  const currentKey = settingsKey(state.settings)
  let content = ''
  if (entries.length === 0) {
    content = `<div class="cache-empty">暂无缓存</div>`
  } else {
    const groups = settingsGroupList()
    const groupKeys = groups.map((g) => settingsKey(g))
    let selectedKey = state.cacheUi.settingsKey
    if (!selectedKey || groupKeys.indexOf(selectedKey) < 0) {
      selectedKey = currentKey
      state.cacheUi.settingsKey = selectedKey
    }
    const groupHtml = groups.length > 1
      ? `<select class="group-select" id="cacheGroupSelect" aria-label="骑行参数分组">` +
          groups.map((g) => {
            const key = settingsKey(g)
            return `<option value="${esc(key)}" ${key === selectedKey ? 'selected' : ''}>${esc(settingsLabel(g))}</option>`
          }).join('') +
        `</select>`
      : `<div class="group-select" style="display:flex;align-items:center;overflow:hidden;white-space:nowrap;text-overflow:ellipsis">${esc(settingsLabel(groups[0]))}</div>`

    const visible = entries
      .filter((e) => settingsKey(e.settings) === selectedKey)
      .sort((a, b) => (Number(b.createdAtMs) || 0) - (Number(a.createdAtMs) || 0))

    let listHtml
    if (visible.length === 0) {
      listHtml = `<div class="cache-empty" style="text-align:left;padding:8px 2px">${selectedKey === currentKey
        ? '当前骑行参数暂无缓存，可切换其它参数查看'
        : '该骑行参数下暂无缓存'}</div>`
    } else {
      listHtml =
        `<div class="cache-list">` +
          visible.map((entry) => {
            const routeCount = entry.result && Array.isArray(entry.result.routes) ? entry.result.routes.length : 0
            const title = `${placeLabel(entry.origin, '起点')} → ${placeLabel(entry.destination, '终点')}`
            const sub = `${routeCount} 个方案 · ${formatDateTime(entry.createdAtMs)}`
            return (
              `<button type="button" class="cache-entry" data-action="open-cache-entry" data-id="${esc(entry.id)}">` +
                `<div class="cache-entry-main">` +
                  `<div class="cache-entry-title">${esc(title)}</div>` +
                  `<div class="cache-entry-sub">${esc(sub)}</div>` +
                `</div>` +
                `<span class="cache-entry-chev">▸</span>` +
              `</button>`
            )
          }).join('') +
        `</div>`
    }

    content =
      `<div class="group-row">` +
        `<label for="cacheGroupSelect">骑行参数</label>` +
        groupHtml +
      `</div>` +
      listHtml
  }

  return (
    `<header class="topbar"><div class="topbar-inner">` +
      `<button type="button" class="text-btn routes-back" data-action="cache-back">返回</button>` +
      `<div class="topbar-title">缓存</div>` +
    `</div></header>` +
    `<main class="page"><div class="cache-page">` +
      renderCacheSettingsCard() +
      content +
    `</div></main>`
  )
}
