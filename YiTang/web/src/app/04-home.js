// ---------------------------------------------------------------------------
// 首页：起终点、城市、骑行参数、支持说明
// ---------------------------------------------------------------------------

let homeSupportExpanded = false

function amapString(v) {
  return typeof v === 'string' ? v.trim() : ''
}

function parseLocationString(v) {
  if (typeof v !== 'string') return null
  const comma = v.indexOf(',')
  if (comma <= 0) return null
  const lng = Number(v.slice(0, comma))
  const lat = Number(v.slice(comma + 1))
  if (!isFinite(lng) || !isFinite(lat) || (lng === 0 && lat === 0)) return null
  return { lng, lat }
}

function parsePois(json) {
  const arr = Array.isArray(json && json.pois) ? json.pois : []
  const out = []
  for (const p of arr) {
    if (!p || typeof p !== 'object') continue
    const name = amapString(p.name)
    const loc = parseLocationString(p.location)
    if (!name || !loc) continue
    out.push({
      id: amapString(p.id),
      name,
      address: amapString(p.address),
      lng: loc.lng,
      lat: loc.lat,
      cityCode: amapString(p.citycode),
    })
  }
  return out
}

function parseCities(json) {
  const arr = Array.isArray(json && json.districts) ? json.districts : []
  const out = []
  for (const d of arr) {
    if (!d || typeof d !== 'object') continue
    const code = amapString(d.citycode)
    const name = amapString(d.name)
    if (!code || !name) continue
    if (!out.some((c) => c.code === code)) out.push({ name, code })
  }
  return out
}

function updateCity(city) {
  const name = String(city && city.name != null ? city.name : '').trim()
  const code = String(city && city.code != null ? city.code : '').trim()
  if (!name || !code) return
  if (state.city.name === name && state.city.code === code) return
  state.city = { name, code }
  persistCity()
}

function swapPlaces() {
  if (!state.origin && !state.destination) return
  const o = state.origin
  state.origin = state.destination
  state.destination = o
  rerender(true)
}

function toggleRideSettings() {
  homeSettingsExpanded = !homeSettingsExpanded
  rerender(true)
}

function changeRideSetting(field, value) {
  const next = sanitizeRideSettings(Object.assign({}, state.settings, { [field]: value }))
  const same = settingsEqual(next, state.settings)
  state.settings = next
  persistSettings()
  if (!same) rerender(true)
}

function stepRideSetting(field, delta) {
  const current = Number(state.settings[field]) || 0
  changeRideSetting(field, current + Number(delta))
}

function restoreRideDefaults() {
  state.settings = defaultRideSettings()
  persistSettings()
  rerender(true)
  toast('已恢复默认骑行参数')
}

function openRideSettingEdit(field) {
  const s = state.settings
  if (field === 'minWalkM') {
    openNumberEdit({
      title: '步行超过（米）',
      initial: String(s.minWalkM),
      unit: '米',
      decimal: false,
      onConfirm: (v) => changeRideSetting('minWalkM', Math.round(v)),
    })
  } else if (field === 'maxRideM') {
    openNumberEdit({
      title: '骑行最远（公里）',
      initial: formatKm(s.maxRideM),
      unit: '公里',
      decimal: true,
      onConfirm: (v) => changeRideSetting('maxRideM', Math.round(v * 1000)),
    })
  } else if (field === 'rideSpeedKmh') {
    openNumberEdit({
      title: '骑行速度（km/h）',
      initial: String(s.rideSpeedKmh),
      unit: 'km/h',
      decimal: false,
      onConfirm: (v) => changeRideSetting('rideSpeedKmh', Math.round(v)),
    })
  }
}

function openNumberEdit({ title, initial, unit, decimal, onConfirm }) {
  const ov = document.createElement('div')
  ov.className = 'overlay'
  ov.innerHTML =
    `<div class="dialog" role="dialog" aria-modal="true">` +
      `<h2 class="dialog-title">${esc(title)}</h2>` +
      `<div class="search-row">` +
        `<input class="search-input" type="text" inputmode="${decimal ? 'decimal' : 'numeric'}" autocomplete="off" value="${esc(initial)}">` +
        (unit ? `<span class="step-unit" style="align-self:center">${esc(unit)}</span>` : '') +
      `</div>` +
      `<div class="dialog-error hidden" data-err></div>` +
      `<div class="dialog-actions">` +
        `<button type="button" class="text-btn" data-a="cancel">取消</button>` +
        `<button type="button" class="text-btn" data-a="ok" style="color:var(--primary);font-weight:650">确定</button>` +
      `</div>` +
    `</div>`
  const close = openOverlay(ov, { backdropClose: true })
  const input = ov.querySelector('input')
  const errEl = ov.querySelector('[data-err]')
  const submit = () => {
    const text = input.value.trim()
    const ok = decimal ? /^\d+(\.\d+)?$/.test(text) : /^\d+$/.test(text)
    const value = Number(text)
    if (!ok || !isFinite(value)) {
      errEl.textContent = '请输入数字'
      errEl.classList.remove('hidden')
      input.focus()
      return
    }
    close()
    onConfirm(value)
  }
  ov.querySelector('[data-a="cancel"]').addEventListener('click', close)
  ov.querySelector('[data-a="ok"]').addEventListener('click', submit)
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault()
      submit()
    }
  })
  input.addEventListener('input', () => errEl.classList.add('hidden'))
  setTimeout(() => {
    try {
      input.focus()
      input.select()
    } catch (e) { /* ignore */ }
  }, 50)
}

function renderRideSettingRow({ field, label, valueText, unit, toggleField, toggleOn, hint, stepDelta, editField }) {
  const hasToggle = !!toggleField
  const toggleHtml = hasToggle
    ? `<button type="button" class="toggle-btn ${toggleOn ? 'on' : 'off'}" data-action="ride-toggle" data-field="${toggleField}">${toggleOn ? '开' : '关'}</button>`
    : ''
  const stepperHtml = stepDelta != null
    ? `<div class="stepper">` +
        `<button type="button" class="step-btn" data-action="ride-step" data-field="${field}" data-delta="${-stepDelta}" aria-label="减少">−</button>` +
        `<button type="button" class="step-input" data-action="ride-edit" data-field="${editField || field}">${esc(valueText)}</button>` +
        `<button type="button" class="step-btn" data-action="ride-step" data-field="${field}" data-delta="${stepDelta}" aria-label="增加">+</button>` +
        `<span class="step-unit">${esc(unit || '')}</span>` +
      `</div>`
    : ''
  return (
    `<div class="setting-row">` +
      `<div class="setting-head">` +
        `<div class="setting-label">${esc(label)}</div>` +
        toggleHtml +
      `</div>` +
      `<div class="setting-hint">${esc(hint)}</div>` +
      stepperHtml +
    `</div>`
  )
}

function renderRideSettingsCard() {
  const s = state.settings
  const chev = homeSettingsExpanded ? '▾' : '▸'
  let body = ''
  if (homeSettingsExpanded) {
    body =
      `<div class="card-body">` +
        renderRideSettingRow({
          field: 'minWalkM',
          label: '步行超过',
          valueText: String(s.minWalkM),
          unit: '米',
          toggleField: 'minWalkEnabled',
          toggleOn: s.minWalkEnabled,
          hint: s.minWalkEnabled
            ? `开：步行达到 ${s.minWalkM} 米才换骑行`
            : '关：不限制步行长度，首末步行都换骑行',
          stepDelta: 100,
        }) +
        renderRideSettingRow({
          field: 'maxRideM',
          label: '骑行最远',
          valueText: formatKm(s.maxRideM),
          unit: '公里',
          toggleField: 'maxRideEnabled',
          toggleOn: s.maxRideEnabled,
          hint: s.maxRideEnabled
            ? `开：骑行接驳不超过 ${formatKm(s.maxRideM)} 公里，也决定站点枚举范围`
            : '关：不限制骑行距离',
          stepDelta: 500,
        }) +
        renderRideSettingRow({
          field: 'rideSpeedKmh',
          label: '骑行速度',
          valueText: String(s.rideSpeedKmh),
          unit: 'km/h',
          toggleField: 'rideSpeedEnabled',
          toggleOn: s.rideSpeedEnabled,
          hint: s.rideSpeedEnabled
            ? `开：按 ${s.rideSpeedKmh} km/h 估算骑行时长`
            : '关：改用高德返回的骑行时长',
          stepDelta: 1,
        }) +
        `<div class="setting-row">` +
          `<div class="setting-head">` +
            `<div class="setting-label">站点枚举</div>` +
            `<button type="button" class="toggle-btn ${s.stationEnumEnabled ? 'on' : 'off'}" data-action="ride-toggle" data-field="stationEnumEnabled">${s.stationEnumEnabled ? '开' : '关'}</button>` +
          `</div>` +
          `<div class="setting-hint">${s.stationEnumEnabled
            ? '开：没有直达时，会找周边站点拼「骑行 + 直达」'
            : '关：不查周边站点，只在现有方案上换首末骑行'}</div>` +
        `</div>` +
        `<div class="setting-actions">` +
          `<button type="button" class="text-btn" data-action="ride-restore">恢复默认</button>` +
        `</div>` +
      `</div>`
  }
  return (
    `<div class="card collapsible">` +
      `<button type="button" class="card-toggle" data-action="toggle-ride-settings" aria-expanded="${homeSettingsExpanded}">` +
        `<span class="card-title">骑行参数</span>` +
        `<span class="card-summary">${esc(settingsSummary(s))}</span>` +
        `<span class="chev">${chev}</span>` +
      `</button>` +
      body +
    `</div>`
  )
}

function renderSupportCard() {
  const chev = homeSupportExpanded ? '▾' : '▸'
  const body = homeSupportExpanded
    ? `<ul class="support-list">` +
        `<li>· 不换乘：只坐一趟公交或地铁，在离终点最近的一站下车，再骑到终点</li>` +
        `<li>· 找不到一趟直达时，会骑到周边站点，拼「骑行 + 一趟直达」</li>` +
        `<li>· 多方案全列出：按总时长升序，自己挑</li>` +
        `<li>· 参数随你调：步行阈值、骑行最远、速度、站点枚举都能开关</li>` +
      `</ul>`
    : ''
  return (
    `<div class="card collapsible support-card">` +
      `<button type="button" class="card-toggle" data-action="toggle-support" aria-expanded="${homeSupportExpanded}">` +
        `<span class="card-title">一趟的特点</span>` +
        `<span class="chev">${chev}</span>` +
      `</button>` +
      body +
    `</div>`
  )
}

function renderHome() {
  const o = state.origin
  const d = state.destination
  const planning = state.planView.status === 'loading'
  const canSubmit = !!o && !!d && !planning
  const submitLabel = planning
    ? '<span class="spinner spinner-sm" style="border-color:rgba(255,255,255,.4);border-top-color:#fff"></span>规划中…'
    : '查路线'

  return (
    `<header class="topbar"><div class="topbar-inner">` +
      `<div class="brand">一趟</div>` +
      `<div class="top-actions">` +
        `<button type="button" class="text-btn" data-action="open-key-settings">Key</button>` +
        `<button type="button" class="text-btn" data-action="open-cache">缓存</button>` +
      `</div>` +
    `</div></header>` +
    `<main class="page">` +
      `<div class="home">` +
        `<div class="card location-card">` +
          `<button type="button" class="loc-row" data-action="open-place" data-field="origin">` +
            `<span class="dot dot-green"></span>` +
            `<span class="loc-label">起点</span>` +
            `<span class="loc-value ${o ? '' : 'empty'}">${esc(o ? o.name : '选择起点')}</span>` +
          `</button>` +
          `<div class="loc-divider">` +
            `<button type="button" class="swap-btn" data-action="swap-places" ${o || d ? '' : 'disabled'} aria-label="对调起点和终点" title="对调起点和终点">⇅</button>` +
          `</div>` +
          `<button type="button" class="loc-row" data-action="open-place" data-field="destination">` +
            `<span class="dot dot-red"></span>` +
            `<span class="loc-label">终点</span>` +
            `<span class="loc-value ${d ? '' : 'empty'}">${esc(d ? d.name : '选择终点')}</span>` +
          `</button>` +
        `</div>` +

        `<button type="button" class="city-row" data-action="open-city">` +
          `<span>当前城市：${esc(state.city.name)}（${esc(state.city.code)}）</span>` +
          `<span class="modify">修改</span>` +
        `</button>` +

        `<button type="button" class="primary-btn" data-action="submit-plan" ${canSubmit ? '' : 'disabled'}>${submitLabel}</button>` +

        renderSupportCard() +
        renderRideSettingsCard() +
      `</div>` +
    `</main>`
  )
}

// ---------------------------------------------------------------------------
// 浏览器定位 + 逆地理
// ---------------------------------------------------------------------------

function locateCurrentFix() {
  return new Promise((resolve, reject) => {
    if (!navigator.geolocation) {
      reject({ userMessage: '当前浏览器不支持定位' })
      return
    }
    navigator.geolocation.getCurrentPosition(
      async (pos) => {
        try {
          const gcj = wgs84ToGcj02(pos.coords.longitude, pos.coords.latitude)
          let address = ''
          let cityName = ''
          let cityCode = ''
          if (state.key) {
            try {
              const json = await amapRequest('v3/geocode/regeo', {
                location: `${gcj.lng},${gcj.lat}`,
                extensions: 'base',
              })
              const geo = json && json.regeocode
              if (geo) {
                address = amapString(geo.formatted_address)
                const comp = geo.addressComponent || {}
                const city = amapString(comp.city)
                const province = amapString(comp.province)
                cityName = city || province
                cityCode = amapString(comp.citycode)
              }
            } catch (e) { /* 逆地理失败不影响用坐标选点 */ }
          }
          resolve({ location: gcj, address, cityName, cityCode })
        } catch (e) {
          reject({ userMessage: '定位失败，请检查定位权限或稍后重试' })
        }
      },
      (err) => {
        if (err && err.code === 1) reject({ userMessage: '没有定位权限' })
        else reject({ userMessage: '定位失败，请检查定位权限或稍后重试' })
      },
      { enableHighAccuracy: false, timeout: 12000, maximumAge: 60000 },
    )
  })
}

// ---------------------------------------------------------------------------
// 地点选择弹窗
// ---------------------------------------------------------------------------

function openPlacePicker(field) {
  if (!state.key) { openGate({ editing: false }); return }
  const isOrigin = field === 'origin'
  let candidates = []
  let searching = false
  let searchError = ''
  let locating = false
  let locateError = ''

  const ov = document.createElement('div')
  ov.className = 'overlay'
  ov.innerHTML =
    `<div class="dialog" role="dialog" aria-modal="true">` +
      `<h2 class="dialog-title">${isOrigin ? '选择起点' : '选择终点'}</h2>` +
      (isOrigin
        ? `<button type="button" class="outline-btn locate-btn" data-locate><span class="locate-label">使用当前位置</span></button>`
        : '') +
      `<div class="search-row">` +
        `<input class="search-input" type="search" placeholder="搜索地点" autocomplete="off">` +
        `<button type="button" class="search-btn" data-search>搜索</button>` +
      `</div>` +
      `<div class="dialog-error hidden" data-error></div>` +
      `<div class="candidate-list hidden" data-list></div>` +
      `<div class="dialog-actions"><button type="button" class="text-btn" data-close>取消</button></div>` +
    `</div>`
  const close = openOverlay(ov, { backdropClose: true })

  const input = ov.querySelector('.search-input')
  const searchBtn = ov.querySelector('[data-search]')
  const errorEl = ov.querySelector('[data-error]')
  const listEl = ov.querySelector('[data-list]')
  const locateBtn = ov.querySelector('[data-locate]')

  const updateError = () => {
    const msg = locateError || searchError
    if (msg) {
      errorEl.textContent = msg
      errorEl.classList.remove('hidden')
    } else {
      errorEl.classList.add('hidden')
      errorEl.textContent = ''
    }
  }
  const updateControls = () => {
    searchBtn.disabled = searching || !input.value.trim()
    searchBtn.textContent = searching ? '搜索中…' : '搜索'
    if (locateBtn) {
      locateBtn.disabled = locating
      locateBtn.innerHTML = locating
        ? '<span class="spinner spinner-sm"></span>定位中…'
        : '使用当前位置'
    }
  }
  const paintCandidates = () => {
    if (candidates.length === 0) {
      listEl.classList.add('hidden')
      listEl.innerHTML = ''
      return
    }
    listEl.classList.remove('hidden')
    listEl.innerHTML = candidates.map((p, i) =>
      `<button type="button" class="candidate-row" data-idx="${i}">` +
        `<div class="candidate-name">${esc(p.name)}</div>` +
        (p.address ? `<div class="candidate-addr">${esc(p.address)}</div>` : '') +
      `</button>`
    ).join('')
  }

  const choose = (place) => {
    const lng = Number(place.lng)
    const lat = Number(place.lat)
    if (!isFinite(lng) || !isFinite(lat)) return
    const resolved = {
      name: place.name || '当前位置',
      lng,
      lat,
      cityCode: place.cityCode || state.city.code,
    }
    if (field === 'origin') state.origin = resolved
    else state.destination = resolved
    close()
    rerender(true)
  }

  const doSearch = async () => {
    const keyword = input.value.trim()
    if (!keyword || searching) return
    if (!state.key) { openGate({ editing: false }); return }
    searching = true
    searchError = ''
    locateError = ''
    candidates = []
    paintCandidates()
    updateError()
    updateControls()
    try {
      const json = await amapRequest('v3/place/text', {
        keywords: keyword,
        city: state.city.code,
        citylimit: 'true',
        offset: '10',
        extensions: 'base',
      })
      candidates = parsePois(json)
      if (candidates.length === 0) searchError = '没有找到这个地点'
    } catch (err) {
      candidates = []
      searchError = friendlyAmapError(err)
    }
    searching = false
    paintCandidates()
    updateError()
    updateControls()
  }

  const doLocate = async () => {
    if (locating) return
    locating = true
    locateError = ''
    searchError = ''
    updateError()
    updateControls()
    try {
      const fix = await locateCurrentFix()
      const cityName = fix.cityName || state.city.name
      const cityCode = fix.cityCode || state.city.code
      if (fix.cityCode) updateCity({ name: cityName, code: cityCode })
      choose({
        name: fix.address || '当前位置',
        lng: fix.location.lng,
        lat: fix.location.lat,
        cityCode,
      })
    } catch (err) {
      locating = false
      locateError = (err && err.userMessage) || '定位失败，请检查定位权限或稍后重试'
      updateError()
      updateControls()
    }
  }

  input.addEventListener('input', updateControls)
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault()
      doSearch()
    }
  })
  searchBtn.addEventListener('click', doSearch)
  if (locateBtn) locateBtn.addEventListener('click', doLocate)
  ov.querySelector('[data-close]').addEventListener('click', close)
  listEl.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-idx]')
    if (!btn) return
    const idx = Number(btn.getAttribute('data-idx'))
    const poi = candidates[idx]
    if (!poi) return
    choose({ name: poi.name, lng: poi.lng, lat: poi.lat, cityCode: poi.cityCode || state.city.code })
  })
  updateControls()
  setTimeout(() => { try { input.focus() } catch (e) { /* ignore */ } }, 50)
}

// ---------------------------------------------------------------------------
// 城市选择弹窗
// ---------------------------------------------------------------------------

function openCityPicker() {
  if (!state.key) { openGate({ editing: false }); return }
  let candidates = []
  let searching = false
  let searchError = ''
  let locating = false
  let locateError = ''

  const ov = document.createElement('div')
  ov.className = 'overlay'
  ov.innerHTML =
    `<div class="dialog" role="dialog" aria-modal="true">` +
      `<h2 class="dialog-title">选择城市</h2>` +
      `<div class="search-row">` +
        `<input class="search-input" type="search" placeholder="输入城市名，如 苏州" autocomplete="off">` +
        `<button type="button" class="search-btn" data-search>搜索</button>` +
      `</div>` +
      `<button type="button" class="outline-btn locate-btn" data-locate style="margin-top:10px"><span class="locate-label">使用当前位置</span></button>` +
      `<div class="dialog-error hidden" data-error></div>` +
      `<div class="candidate-list hidden" data-list></div>` +
      `<div class="dialog-actions"><button type="button" class="text-btn" data-close>取消</button></div>` +
    `</div>`
  const close = openOverlay(ov, { backdropClose: true })

  const input = ov.querySelector('.search-input')
  const searchBtn = ov.querySelector('[data-search]')
  const locateBtn = ov.querySelector('[data-locate]')
  const errorEl = ov.querySelector('[data-error]')
  const listEl = ov.querySelector('[data-list]')

  const updateError = () => {
    const msg = locateError || searchError
    if (msg) {
      errorEl.textContent = msg
      errorEl.classList.remove('hidden')
    } else {
      errorEl.classList.add('hidden')
      errorEl.textContent = ''
    }
  }
  const updateControls = () => {
    searchBtn.disabled = searching || !input.value.trim()
    searchBtn.textContent = searching ? '搜索中…' : '搜索'
    locateBtn.disabled = locating
    locateBtn.innerHTML = locating
      ? '<span class="spinner spinner-sm"></span>定位中…'
      : '使用当前位置'
  }
  const paintCandidates = () => {
    if (candidates.length === 0) {
      listEl.classList.add('hidden')
      listEl.innerHTML = ''
      return
    }
    listEl.classList.remove('hidden')
    listEl.innerHTML = candidates.map((c, i) =>
      `<button type="button" class="candidate-row" data-idx="${i}">` +
        `<span class="candidate-name">${esc(c.name)}</span><span class="candidate-code">${esc(c.code)}</span>` +
      `</button>`
    ).join('')
  }

  const doSearch = async () => {
    const keyword = input.value.trim()
    if (!keyword || searching) return
    if (!state.key) { openGate({ editing: false }); return }
    searching = true
    searchError = ''
    locateError = ''
    candidates = []
    paintCandidates()
    updateError()
    updateControls()
    try {
      const json = await amapRequest('v3/config/district', {
        keywords: keyword,
        subdistrict: '0',
        extensions: 'base',
      })
      candidates = parseCities(json)
      if (candidates.length === 0) searchError = '没有找到这个城市'
    } catch (err) {
      candidates = []
      searchError = friendlyAmapError(err)
    }
    searching = false
    paintCandidates()
    updateError()
    updateControls()
  }

  const doLocate = async () => {
    if (locating) return
    locating = true
    locateError = ''
    searchError = ''
    updateError()
    updateControls()
    try {
      const fix = await locateCurrentFix()
      if (!fix.cityCode) {
        locating = false
        locateError = '没有找到这个城市'
        updateError()
        updateControls()
        return
      }
      updateCity({ name: fix.cityName || fix.cityCode, code: fix.cityCode })
      close()
      rerender(true)
      toast(`当前城市已切换为${state.city.name}`)
    } catch (err) {
      locating = false
      locateError = (err && err.userMessage) || '定位失败，请检查定位权限或稍后重试'
      updateError()
      updateControls()
    }
  }

  input.addEventListener('input', updateControls)
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault()
      doSearch()
    }
  })
  searchBtn.addEventListener('click', doSearch)
  locateBtn.addEventListener('click', doLocate)
  ov.querySelector('[data-close]').addEventListener('click', close)
  listEl.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-idx]')
    if (!btn) return
    const city = candidates[Number(btn.getAttribute('data-idx'))]
    if (!city) return
    updateCity(city)
    close()
    rerender(true)
    toast(`当前城市已切换为${state.city.name}`)
  })
  updateControls()
  setTimeout(() => { try { input.focus() } catch (e) { /* ignore */ } }, 50)
}
