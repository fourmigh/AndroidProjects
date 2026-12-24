/* 一趟 · 网页版（单 HTML）
 * 算法复用 shared 的 Kotlin/JS 门面（YiTangJsApi.plan），
 * 本文件负责：Key 启动门禁、高德 Web 服务请求、浏览/缓存/地图/分享 UI。
 *
 * 源码按 01~09 分文件放在 web/src/app/，由 web/build.mjs 拼进同一个 IIFE，
 * 再与 shared 的 Kotlin/JS 产物一起内联成唯一的 web/index.html。
 */

// ---------------------------------------------------------------------------
// 常量
// ---------------------------------------------------------------------------

const STORAGE_KEY = 'yitang.webKey'
const STORAGE_CITY = 'yitang.city.v1'
const STORAGE_SETTINGS = 'yitang.rideSettings.v1'
const STORAGE_CACHE_SETTINGS = 'yitang.cacheSettings.v1'
const STORAGE_PLAN_CACHE = 'yitang.planCache.v1'

const GATE_URL_APPLY = 'https://console.amap.com/dev/key/app'
const GATE_URL_HOME = 'https://lbs.amap.com/'
const GATE_URL_AUTH = 'https://console.amap.com/dev/user/permission'
const GATE_URL_DOC = 'https://lbs.amap.com/api/webservice/guide/create-project/get-key'
const GATE_URL_QUOTA = 'https://console.amap.com/dev/flow/manage'

const DEFAULT_CITY = { name: '上海市', code: '021' }
const DEFAULT_CACHE_SETTINGS = {
  cacheEnabled: true,
  minTripEnabled: true,
  minTripM: 500,
  matchRadiusEnabled: true,
  matchRadiusM: 300,
}
const FALLBACK_RIDE_SETTINGS = {
  minWalkM: 800,
  maxRideM: 5000,
  rideSpeedKmh: 15,
  minWalkEnabled: true,
  maxRideEnabled: true,
  rideSpeedEnabled: true,
  stationEnumEnabled: true,
  transportMode: 'ALL',
}

const TAG_TEXT = {
  RECOMMENDED: '推荐',
  DIRECT: '直达',
  HAS_TAXI: '含打车',
  FASTEST: '最快',
  LEAST_WALK: '少走路',
  FEWEST_TRANSFER: '少换乘',
  CHEAPEST: '最省',
}
const TAG_ORDER = ['RECOMMENDED', 'HAS_TAXI', 'DIRECT', 'FASTEST', 'LEAST_WALK', 'FEWEST_TRANSFER', 'CHEAPEST']

const CANVAS_COLORS = {
  WALK: '#8C959F',
  RIDE: '#E8710A',
  BUS: '#D1242F',
  METRO: '#1F6FEB',
  TRAIN: '#8250DF',
  TAXI: '#8250DF',
  GREEN: '#2DA44E',
  RED: '#CF222E',
  FOCUS: '#1E88E5',
}

// 12px 线性图标（跟随 currentColor）
const GL = {
  rail: '<svg viewBox="0 0 16 16" aria-hidden="true"><rect x="2.5" y="1.8" width="11" height="9.4" rx="2.4" fill="none" stroke="currentColor" stroke-width="1.5"/><path d="M4.2 5.2h7.6M5 13.4l1.4-2M11 13.4l-1.4-2" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/><circle cx="5.3" cy="8.3" r="1" fill="currentColor"/><circle cx="10.7" cy="8.3" r="1" fill="currentColor"/></svg>',
  bus: '<svg viewBox="0 0 16 16" aria-hidden="true"><rect x="1.8" y="2.1" width="12.4" height="9.6" rx="2.1" fill="none" stroke="currentColor" stroke-width="1.5"/><path d="M1.8 6h12.4M4.8 13.6l1.2-1.9M11.2 13.6l-1.2-1.9" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/><circle cx="5" cy="9.1" r="1" fill="currentColor"/><circle cx="11" cy="9.1" r="1" fill="currentColor"/></svg>',
  walk: '<svg viewBox="0 0 16 16" aria-hidden="true"><circle cx="8.2" cy="2.5" r="1.5" fill="currentColor"/><path d="M7.4 5.1l-1 4 2 1.5v3.6M7.4 5.1l3.2 1.4 1.4 2M8.4 10.6l2.2-1.8" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/></svg>',
  pin: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 21s7-5.6 7-11a7 7 0 1 0-14 0c0 5.4 7 11 7 11z"/><circle cx="12" cy="10" r="2.4"/></svg>',
  trash: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M4 7h16M9.5 7V4.5h5V7M6.5 7l.8 12a1.5 1.5 0 0 0 1.5 1.4h6.4a1.5 1.5 0 0 0 1.5-1.4l.8-12M10 11v5.5M14 11v5.5"/></svg>',
  refresh: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M20 11.5a8 8 0 1 0-2.34 5.66M20 4.5v7h-7"/></svg>',
}

// ---------------------------------------------------------------------------
// 本地存储（file:// 或隐私模式下 localStorage 可能不可用，退化为内存）
// ---------------------------------------------------------------------------

const memoryStore = new Map()
let storageWritable = true
try {
  const testKey = '__yitang_storage_test__'
  localStorage.setItem(testKey, '1')
  localStorage.removeItem(testKey)
} catch (e) {
  storageWritable = false
}

function storeGet(key) {
  try {
    const v = localStorage.getItem(key)
    if (v !== null) return v
  } catch (e) { /* ignore */ }
  return memoryStore.has(key) ? memoryStore.get(key) : null
}

function storeSet(key, value) {
  memoryStore.set(key, value)
  try {
    localStorage.setItem(key, value)
    return true
  } catch (e) {
    storageWritable = false
    return false
  }
}

function storeRemove(key) {
  memoryStore.delete(key)
  try { localStorage.removeItem(key) } catch (e) { /* ignore */ }
}

function parseJsonSafe(text, fallback) {
  if (!text) return fallback
  try { return JSON.parse(text) } catch (e) { return fallback }
}

// ---------------------------------------------------------------------------
// shared Kotlin/JS 门面
// ---------------------------------------------------------------------------

let sharedApi = null
try {
  const root = globalThis['YiTang:shared']
  sharedApi = root && root.org && root.org.caojun && root.org.caojun.yitang && root.org.caojun.yitang.api
  if (sharedApi) {
    sharedApi.setHttpTransport((url) => fetch(url, { method: 'GET', cache: 'no-store' }).then((r) => r.text()))
  }
} catch (e) {
  console.error('加载 shared 算法模块失败', e)
  sharedApi = null
}

// ---------------------------------------------------------------------------
// 状态
// ---------------------------------------------------------------------------

const state = {
  key: null,
  city: { ...DEFAULT_CITY },
  settings: { ...FALLBACK_RIDE_SETTINGS },
  cacheSettings: { ...DEFAULT_CACHE_SETTINGS },
  cacheEntries: [],
  origin: null,
  destination: null,
  view: 'home', // home | routes | cache
  planView: {
    status: 'idle', // idle | loading | success | error
    origin: null,
    destination: null,
    settings: null,
    result: null,
    fromCache: false,
    cacheEntryId: null,
    error: '',
    errorInfo: '',
    errorKind: '',
  },
  routesUi: { selectedKey: null, expandedKey: null, directOnly: false },
  cacheUi: { settingsKey: null },
}

let homeSettingsExpanded = false
let cacheSettingsExpanded = false
let planSeq = 0
let suppressClickUntil = 0
let gateSubmitting = false

// ---------------------------------------------------------------------------
// 通用工具
// ---------------------------------------------------------------------------

function esc(value) {
  return String(value == null ? '' : value).replace(/[&<>"']/g, (ch) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[ch]))
}

function clamp(v, min, max) {
  return Math.min(max, Math.max(min, v))
}

function uuid() {
  try {
    if (globalThis.crypto && typeof globalThis.crypto.randomUUID === 'function') {
      return globalThis.crypto.randomUUID()
    }
  } catch (e) { /* ignore */ }
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}-${Math.random().toString(36).slice(2, 10)}`
}

function pad2(n) { return String(n).padStart(2, '0') }

function formatDateTime(ms) {
  const d = new Date(ms)
  if (isNaN(d.getTime())) return ''
  return `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`
}

function timestampForName() {
  const d = new Date()
  return `${d.getFullYear()}${pad2(d.getMonth() + 1)}${pad2(d.getDate())}_${pad2(d.getHours())}${pad2(d.getMinutes())}${pad2(d.getSeconds())}`
}

function haversineMeters(a, b) {
  const R = 6371000
  const dLat = (b.lat - a.lat) * Math.PI / 180
  const dLng = (b.lng - a.lng) * Math.PI / 180
  const lat1 = a.lat * Math.PI / 180
  const lat2 = b.lat * Math.PI / 180
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) ** 2
  return 2 * R * Math.asin(Math.sqrt(clamp(h, 0, 1)))
}

// ---------------------------------------------------------------------------
// 显示格式化
// ---------------------------------------------------------------------------

function formatFare(fare) {
  const f = Number(fare) || 0
  if (f <= 0) return '0'
  const rounded = Math.round(f * 10) / 10
  return rounded === Math.trunc(rounded) ? String(Math.trunc(rounded)) : rounded.toFixed(1)
}

function formatKm(meters) {
  return (Number(meters) / 1000).toFixed(1)
}

function formatHhmm(hhmm) {
  const t = String(hhmm || '').trim()
  if (t.length !== 4 || !/^\d{4}$/.test(t)) return t
  return `${t.slice(0, 2)}:${t.slice(2)}`
}

function durationText(seconds) {
  const s = Number(seconds) || 0
  if (s <= 0) return '—'
  if (s < 60) return '不足 1 分钟'
  if (s < 3600) return `${Math.ceil(s / 60)} 分钟`
  let h = Math.floor(s / 3600)
  let m = Math.ceil((s % 3600) / 60)
  if (m === 60) { h += 1; m = 0 }
  return m === 0 ? `${h} 小时` : `${h} 小时 ${m} 分`
}

function distanceText(meters) {
  const m = Number(meters) || 0
  if (m <= 0) return '0 米'
  if (m < 1000) return `${m} 米`
  return `${(m / 1000).toFixed(1)} 公里`
}

function transfersText(n) {
  return n <= 0 ? '直达' : `换乘 ${n} 次`
}

function tagText(tag) { return TAG_TEXT[tag] || tag }

function settingsSummary(s) {
  return `${s.minWalkM} 米 / ${formatKm(s.maxRideM)} 公里 / ${s.rideSpeedKmh} km/h`
}

function settingsOffSuffix(s) {
  const off = []
  if (!s.minWalkEnabled) off.push('步行超过')
  if (!s.maxRideEnabled) off.push('骑行最远')
  if (!s.rideSpeedEnabled) off.push('骑行速度')
  if (!s.stationEnumEnabled) off.push('站点枚举')
  return off.length ? `（${off.join('、')}关）` : ''
}

function settingsLabel(s) {
  return settingsSummary(s) + settingsOffSuffix(s)
}

function settingsKey(s) {
  return [
    s.minWalkM, s.maxRideM, s.rideSpeedKmh,
    s.minWalkEnabled ? 1 : 0, s.maxRideEnabled ? 1 : 0,
    s.rideSpeedEnabled ? 1 : 0, s.stationEnumEnabled ? 1 : 0,
    'ALL',
  ].join('|')
}

function settingsEqual(a, b) {
  return settingsKey(a) === settingsKey(b)
}

// ---------------------------------------------------------------------------
// 参数读取/清洗
// ---------------------------------------------------------------------------

function sanitizeRideSettings(raw) {
  const d = { ...FALLBACK_RIDE_SETTINGS }
  const s = Object.assign({}, d, raw || {})
  return {
    minWalkM: clamp(Math.round(Number(s.minWalkM) || 0), 0, 100000),
    maxRideM: clamp(Math.round(Number(s.maxRideM) || 0), 100, 100000),
    rideSpeedKmh: clamp(Math.round(Number(s.rideSpeedKmh) || 0), 1, 60),
    minWalkEnabled: s.minWalkEnabled !== false,
    maxRideEnabled: s.maxRideEnabled !== false,
    rideSpeedEnabled: s.rideSpeedEnabled !== false,
    stationEnumEnabled: s.stationEnumEnabled !== false,
    transportMode: 'ALL',
  }
}

function sanitizeCacheSettings(raw) {
  const s = Object.assign({}, DEFAULT_CACHE_SETTINGS, raw || {})
  return {
    cacheEnabled: s.cacheEnabled !== false,
    minTripEnabled: s.minTripEnabled !== false,
    minTripM: clamp(Math.round(Number(s.minTripM) || 0), 0, 10000),
    matchRadiusEnabled: s.matchRadiusEnabled !== false,
    matchRadiusM: clamp(Math.round(Number(s.matchRadiusM) || 0), 0, 10000),
  }
}

function defaultRideSettings() {
  let d = { ...FALLBACK_RIDE_SETTINGS }
  try {
    if (sharedApi && sharedApi.defaultRideSettingsJson) {
      d = Object.assign(d, JSON.parse(sharedApi.defaultRideSettingsJson()))
    }
  } catch (e) { /* ignore */ }
  return sanitizeRideSettings(d)
}

function loadStoredState() {
  const savedKey = storeGet(STORAGE_KEY)
  state.key = savedKey && savedKey.trim() ? savedKey.trim() : null

  const city = parseJsonSafe(storeGet(STORAGE_CITY), null)
  if (city && typeof city.name === 'string' && typeof city.code === 'string' && city.name.trim() && city.code.trim()) {
    state.city = { name: city.name.trim(), code: city.code.trim() }
  } else {
    state.city = { ...DEFAULT_CITY }
  }

  state.settings = sanitizeRideSettings(parseJsonSafe(storeGet(STORAGE_SETTINGS), defaultRideSettings()))
  state.cacheSettings = sanitizeCacheSettings(parseJsonSafe(storeGet(STORAGE_CACHE_SETTINGS), DEFAULT_CACHE_SETTINGS))
  state.cacheEntries = loadCacheEntriesFromStorage()
}

function loadCacheEntriesFromStorage() {
  const raw = parseJsonSafe(storeGet(STORAGE_PLAN_CACHE), null)
  const list = raw && Array.isArray(raw.entries) ? raw.entries : []
  const out = []
  for (const e of list) {
    if (!e || typeof e !== 'object') continue
    if (!e.id || !e.origin || !e.destination || !e.settings || !e.result) continue
    const settings = sanitizeRideSettings(e.settings)
    if (e.settings.transportMode && e.settings.transportMode !== 'ALL') continue
    const origin = sanitizePlace(e.origin)
    const destination = sanitizePlace(e.destination)
    if (!origin || !destination) continue
    out.push({
      id: String(e.id),
      origin,
      destination,
      settings,
      result: e.result,
      createdAtMs: Number(e.createdAtMs) || 0,
    })
  }
  return out
}

function sanitizePlace(p) {
  if (!p || typeof p !== 'object') return null
  const name = typeof p.name === 'string' ? p.name : ''
  const lng = Number(p.lng)
  const lat = Number(p.lat)
  const cityCode = typeof p.cityCode === 'string' ? p.cityCode : ''
  if (!name || !isFinite(lng) || !isFinite(lat)) return null
  return { name, lng, lat, cityCode }
}

function requestPlace(p) {
  return {
    name: p.name,
    lng: p.lng,
    lat: p.lat,
    cityCode: p.cityCode || state.city.code || DEFAULT_CITY.code,
  }
}

function persistCity() {
  storeSet(STORAGE_CITY, JSON.stringify(state.city))
}

function persistSettings() {
  storeSet(STORAGE_SETTINGS, JSON.stringify(state.settings))
}

function persistCacheSettings() {
  storeSet(STORAGE_CACHE_SETTINGS, JSON.stringify(state.cacheSettings))
}

function persistCacheEntries() {
  const ok = storeSet(STORAGE_PLAN_CACHE, JSON.stringify({ version: 1, entries: state.cacheEntries }))
  if (!ok) toast('本地存储空间不足，缓存仅保留在本次会话')
}

// ---------------------------------------------------------------------------
// 高德 Web 服务请求（Key 校验 / POI / 城市 / 逆地理）
// ---------------------------------------------------------------------------

class AmapError extends Error {
  constructor({ kind, info, infocode }) {
    super(info || kind || 'AmapError')
    this.name = 'AmapError'
    this.kind = kind || 'OTHER'
    this.info = info || ''
    this.infocode = infocode || ''
  }
}

function classifyInfo(info) {
  const text = String(info || '')
  if (text.includes('CUQPS')) return 'RATE_LIMIT'
  if (text.includes('USERKEY') || text.includes('INVALID_USER')) return 'KEY'
  if (text.includes('OVER_LIMIT') || text.includes('DAILY')) return 'QUOTA'
  if (text.startsWith('NETWORK_')) return 'NETWORK'
  if (text === 'MALFORMED_BODY') return 'MALFORMED'
  return 'OTHER'
}

async function fetchAmapJsonWithKey(path, params, key) {
  const url = new URL('https://restapi.amap.com/' + path)
  url.searchParams.set('key', key)
  url.searchParams.set('output', 'json')
  Object.entries(params || {}).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') url.searchParams.set(k, String(v))
  })
  let res
  try {
    res = await fetch(url.toString(), { method: 'GET', cache: 'no-store' })
  } catch (e) {
    throw new AmapError({ kind: 'NETWORK', info: 'NETWORK_FETCH', infocode: '-1' })
  }
  let text
  try {
    text = await res.text()
  } catch (e) {
    throw new AmapError({ kind: 'NETWORK', info: 'NETWORK_READ', infocode: '-1' })
  }
  let json
  try {
    json = JSON.parse(text)
  } catch (e) {
    throw new AmapError({ kind: 'MALFORMED', info: 'MALFORMED_BODY', infocode: '-1' })
  }
  if (String(json.status) !== '1') {
    const info = String(json.info || '')
    const infocode = String(json.infocode || '')
    throw new AmapError({ kind: classifyInfo(info), info, infocode })
  }
  return json
}

async function amapRequest(path, params) {
  if (!state.key) {
    throw new AmapError({ kind: 'KEY', info: 'NO_KEY', infocode: '-1' })
  }
  return fetchAmapJsonWithKey(path, params, state.key)
}

function friendlyAmapError(err) {
  const kind = err && err.kind ? err.kind : 'OTHER'
  const info = err && err.info ? err.info : ''
  const infocode = err && err.infocode ? err.infocode : ''
  if (kind === 'KEY') return `高德 Key 无效或平台类型不匹配（${info || infocode}）`
  if (kind === 'QUOTA') return `今日配额已用尽，请明天再试（${info || infocode}）`
  if (kind === 'NETWORK') return `网络请求失败，请检查网络（${info || 'NETWORK'}）`
  if (kind === 'MALFORMED') return '接口返回异常，请稍后重试'
  if (kind === 'RATE_LIMIT') return `请求过于频繁，请稍后重试（${info || infocode}）`
  return `高德接口返回错误：${info || '未知错误'}${infocode && infocode !== '-1' ? `（${infocode}）` : ''}`
}

function friendlyPlanError(resp) {
  const kind = resp.kind || classifyInfo(resp.info || resp.error || '')
  const info = resp.info || resp.error || ''
  if (kind === 'KEY') return `高德 Key 无效或平台类型不匹配（${info}）`
  if (kind === 'QUOTA') return `今日配额已用尽，请明天再试（${info}）`
  if (kind === 'NETWORK') return '网络请求失败，请检查网络'
  if (kind === 'MALFORMED') return '接口返回异常，请稍后重试'
  if (kind === 'RATE_LIMIT') return `请求过于频繁，请稍后重试（${info}）`
  if (kind === 'BAD_REQUEST') return `规划失败：${info || '请求参数错误'}`
  return `规划失败：${info || '未知错误'}`
}

// ---------------------------------------------------------------------------
// 第三方坐标 WGS-84 → 高德 GCJ-02（浏览器定位用）
// ---------------------------------------------------------------------------

function outOfChina(lng, lat) {
  return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
}

function transformLat(x, y) {
  let ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x))
  ret += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0
  ret += (20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin(y / 3.0 * Math.PI)) * 2.0 / 3.0
  ret += (160.0 * Math.sin(y / 12.0 * Math.PI) + 320 * Math.sin(y * Math.PI / 30.0)) * 2.0 / 3.0
  return ret
}

function transformLng(x, y) {
  let ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x))
  ret += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0
  ret += (20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin(x / 3.0 * Math.PI)) * 2.0 / 3.0
  ret += (150.0 * Math.sin(x / 12.0 * Math.PI) + 300.0 * Math.sin(x / 30.0 * Math.PI)) * 2.0 / 3.0
  return ret
}

function wgs84ToGcj02(lng, lat) {
  if (outOfChina(lng, lat)) return { lng, lat }
  const a = 6378245.0
  const ee = 0.00669342162296594323
  const dLat = transformLat(lng - 105.0, lat - 35.0)
  const dLng = transformLng(lng - 105.0, lat - 35.0)
  const radLat = lat / 180.0 * Math.PI
  let magic = Math.sin(radLat)
  magic = 1 - ee * magic * magic
  const sqrtMagic = Math.sqrt(magic)
  const mgLat = lat + (dLat * 180.0) / ((a * (1 - ee)) / (magic * sqrtMagic) * Math.PI)
  const mgLng = lng + (dLng * 180.0) / (a / sqrtMagic * Math.cos(radLat) * Math.PI)
  return { lng: mgLng, lat: mgLat }
}
