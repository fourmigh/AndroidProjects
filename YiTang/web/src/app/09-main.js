// ---------------------------------------------------------------------------
// 渲染入口、事件委托、长按分享与初始化
// ---------------------------------------------------------------------------

function afterRender() {
  if (state.view === 'routes') {
    layoutRouteBadges()
    requestAnimationFrame(() => {
      layoutRouteBadges()
      drawMiniMap()
    })
  }
}

function render() {
  const app = document.getElementById('app')
  if (!app) return
  if (state.view === 'home') app.innerHTML = renderHome()
  else if (state.view === 'routes') app.innerHTML = renderRoutes()
  else if (state.view === 'cache') app.innerHTML = renderCache()
  afterRender()
}

function rerender(preserveScroll, after) {
  const y = window.scrollY
  render()
  if (preserveScroll) window.scrollTo(0, y)
  if (typeof after === 'function') requestAnimationFrame(after)
}

function submitHomePlan() {
  if (!state.key) {
    openGate({ editing: false })
    return
  }
  if (!state.origin || !state.destination) return
  startPlan(state.origin, state.destination, state.settings, { forceRefresh: false, source: 'home' })
}

function onAppClick(e) {
  if (Date.now() < suppressClickUntil) {
    e.preventDefault()
    e.stopPropagation()
    return
  }
  const el = e.target.closest ? e.target.closest('[data-action]') : null
  if (!el) return
  const action = el.getAttribute('data-action')
  switch (action) {
    // 首页
    case 'open-key-settings':
      openKeySettings()
      break
    case 'open-cache':
      openCachePage()
      break
    case 'open-place':
      openPlacePicker(el.getAttribute('data-field'))
      break
    case 'swap-places':
      swapPlaces()
      break
    case 'open-city':
      openCityPicker()
      break
    case 'submit-plan':
      submitHomePlan()
      break
    case 'toggle-support':
      homeSupportExpanded = !homeSupportExpanded
      rerender(true)
      break
    case 'toggle-ride-settings':
      toggleRideSettings()
      break
    case 'ride-toggle': {
      const field = el.getAttribute('data-field')
      if (field in state.settings) changeRideSetting(field, !state.settings[field])
      break
    }
    case 'ride-step':
      stepRideSetting(el.getAttribute('data-field'), Number(el.getAttribute('data-delta')))
      break
    case 'ride-edit':
      openRideSettingEdit(el.getAttribute('data-field'))
      break
    case 'ride-restore':
      restoreRideDefaults()
      break

    // 路线页
    case 'routes-back':
      routesBack()
      break
    case 'refresh-route':
      requestRefreshRoute()
      break
    case 'delete-route-cache':
      requestDeleteRouteCache()
      break
    case 'open-full-map':
      openFullMap()
      break
    case 'routes-retry':
      retryRoutePlan()
      break
    case 'filter-routes':
      switchRoutesFilter(el.getAttribute('data-direct') === '1')
      break
    case 'route-card':
      onRouteCardClick(el.getAttribute('data-card-key'))
      break
    case 'toggle-via':
      toggleViaSegment(el.getAttribute('data-route-key'), Number(el.getAttribute('data-index')))
      break
    case 'open-seg-map':
      showSegmentMap(Number(el.getAttribute('data-index')))
      break

    // 缓存页
    case 'cache-back':
      cacheBack()
      break
    case 'toggle-cache-settings':
      toggleCacheSettings()
      break
    case 'cache-toggle': {
      const field = el.getAttribute('data-field')
      if (field in state.cacheSettings) changeCacheSetting(field, !state.cacheSettings[field])
      break
    }
    case 'cache-step':
      stepCacheSetting(el.getAttribute('data-field'), Number(el.getAttribute('data-delta')))
      break
    case 'cache-edit':
      openCacheSettingEdit(el.getAttribute('data-field'))
      break
    case 'cache-clear':
      clearCacheConfirm()
      break
    case 'open-cache-entry':
      openCacheEntry(el.getAttribute('data-id'))
      break
    default:
      break
  }
}

function onAppChange(e) {
  const target = e.target
  if (target && target.id === 'cacheGroupSelect') {
    switchCacheGroup(target.value)
  }
}

// ---------------------------------------------------------------------------
// 长按卡片触发分享（兼容触屏与鼠标）
// ---------------------------------------------------------------------------

let pressTimer = null
let pressStart = null
let longPressFired = false

function cancelPress() {
  if (pressTimer) {
    clearTimeout(pressTimer)
    pressTimer = null
  }
  pressStart = null
}

function onPointerDown(e) {
  if (e.pointerType === 'mouse' && e.button !== 0) return
  const card = e.target.closest ? e.target.closest('.route-card') : null
  if (!card) return
  if (e.target.closest('button, a')) return
  const key = card.getAttribute('data-card-key')
  if (!key) return
  longPressFired = false
  cancelPress()
  pressStart = { x: e.clientX, y: e.clientY }
  pressTimer = setTimeout(() => {
    pressTimer = null
    longPressFired = true
    suppressClickUntil = Date.now() + 800
    try {
      if (navigator.vibrate) navigator.vibrate(12)
    } catch (err) { /* ignore */ }
    state.routesUi.selectedKey = key
    const routes = state.planView.result && Array.isArray(state.planView.result.routes)
      ? state.planView.result.routes
      : []
    const scored = routes.find((s) => s && s.route && routeDedupeKey(s.route) === key)
    rerender(true)
    if (scored) shareScoredRoute(scored)
  }, 520)
}

function onPointerMove(e) {
  if (!pressTimer || !pressStart) return
  if (Math.abs(e.clientX - pressStart.x) > 10 || Math.abs(e.clientY - pressStart.y) > 10) {
    cancelPress()
  }
}

function onPointerUp() {
  cancelPress()
  if (longPressFired) suppressClickUntil = Date.now() + 120
  longPressFired = false
}

function onPointerCancel() {
  cancelPress()
  longPressFired = false
}

// ---------------------------------------------------------------------------
// 初始化
// ---------------------------------------------------------------------------

function init() {
  loadStoredState()
  const app = document.getElementById('app')
  if (!app) return
  app.addEventListener('click', onAppClick)
  app.addEventListener('change', onAppChange)
  app.addEventListener('pointerdown', onPointerDown)
  app.addEventListener('contextmenu', (e) => {
    if (e.target.closest && e.target.closest('.route-card')) e.preventDefault()
  })
  window.addEventListener('pointermove', onPointerMove)
  window.addEventListener('pointerup', onPointerUp)
  window.addEventListener('pointercancel', onPointerCancel)
  window.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && overlayStack.length > 0) {
      closeOverlay(overlayStack[overlayStack.length - 1].el)
    }
  })
  if (!sharedApi) {
    openGate({ editing: false })
    return
  }
  if (!state.key) {
    openGate({ editing: false })
    return
  }
  showApp()
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', init)
} else {
  init()
}
