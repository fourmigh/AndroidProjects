// ---------------------------------------------------------------------------
// Toast / 遮罩 / 确认对话框
// ---------------------------------------------------------------------------

let toastTimer = null
function toast(message) {
  const el = document.getElementById('toast')
  if (!el) return
  el.textContent = message
  el.classList.add('show')
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => el.classList.remove('show'), 2800)
}

const overlayStack = []

function openOverlay(el, options = {}) {
  let closed = false
  const close = () => {
    if (closed) return
    closed = true
    const idx = overlayStack.findIndex((item) => item.el === el)
    if (idx >= 0) overlayStack.splice(idx, 1)
    el.remove()
    if (typeof options.onClose === 'function') {
      try { options.onClose() } catch (e) { console.error(e) }
    }
  }
  el._close = close
  if (options.backdropClose) {
    el.addEventListener('click', (e) => {
      if (e.target === el) close()
    })
  }
  document.getElementById('modalRoot').appendChild(el)
  overlayStack.push({ el, close })
  return close
}

function closeOverlay(el) {
  if (el && typeof el._close === 'function') el._close()
}

function confirmDialog({ title, message, confirmText = '确定', cancelText = '取消', danger = false, onConfirm }) {
  const ov = document.createElement('div')
  ov.className = 'overlay'
  ov.innerHTML =
    `<div class="dialog" role="dialog" aria-modal="true">` +
    `<h2 class="dialog-title">${esc(title)}</h2>` +
    `<p class="dialog-text">${esc(message)}</p>` +
    `<div class="dialog-actions">` +
    `<button type="button" class="text-btn" data-a="cancel">${esc(cancelText)}</button>` +
    `<button type="button" class="text-btn ${danger ? 'danger-btn' : ''}" data-a="ok">${esc(confirmText)}</button>` +
    `</div></div>`
  const close = openOverlay(ov, { backdropClose: true })
  ov.querySelector('[data-a="cancel"]').addEventListener('click', close)
  ov.querySelector('[data-a="ok"]').addEventListener('click', () => {
    close()
    if (typeof onConfirm === 'function') onConfirm()
  })
  return close
}

// ---------------------------------------------------------------------------
// 高德 Key 校验与启动门禁
// ---------------------------------------------------------------------------

function gateFailure(err) {
  const kind = err && err.kind ? err.kind : 'OTHER'
  const info = err && err.info ? err.info : ''
  const code = err && err.infocode ? String(err.infocode) : ''
  if (kind === 'NETWORK') {
    return { ok: false, html: esc('网络请求失败，请检查网络连接后重试。') }
  }
  if (kind === 'MALFORMED') {
    return { ok: false, html: esc('高德接口返回异常，请稍后重试。') }
  }
  let message
  if (code === '10001') {
    message = 'Key 无效：请确认复制了完整的 32 位 Key，没有多余空格或换行。若是刚申请的 Key，请稍等几分钟再试。'
  } else if (code === '10003') {
    message = '该 Key 今日调用配额已用完，请明天再试，或换一个 Key。'
  } else if (code === '10009') {
    message = '平台类型不匹配：这个 Key 不是「Web服务」类型（可能是 Android 平台或 Web端(JS API) 的 Key）。请回到高德控制台重新「添加 Key」，服务平台必须选择「Web服务」。'
  } else if (code === '10004' || kind === 'RATE_LIMIT') {
    message = '请求过于频繁，请稍后重试。'
  } else if (kind === 'KEY') {
    message = `Key 无效或平台类型不匹配（${info || code || '未知错误'}）。`
  } else if (kind === 'QUOTA') {
    message = `该 Key 的调用配额已用完（${info || code || '配额不足'}）。`
  } else {
    message = `验证失败：${info || '未知错误'}${code && code !== '-1' ? `（错误码 ${code}）` : ''}`
  }
  let html = esc(message)
  if (code === '10003' || kind === 'QUOTA') {
    html += `<br><a href="${GATE_URL_QUOTA}" target="_blank" rel="noopener noreferrer">前往高德控制台查看配额用量 ↗</a>`
  } else if (code === '10001' || code === '10009' || kind === 'KEY') {
    html += `<br><a href="${GATE_URL_APPLY}" target="_blank" rel="noopener noreferrer">前往高德控制台检查 / 重新申请 Web服务 Key ↗</a>`
  }
  return { ok: false, html }
}

async function validateKey(key) {
  try {
    // 用一次逆地理编码验证 Key 是否可用；只需从上海人民广场取回一个地址。
    await fetchAmapJsonWithKey('v3/geocode/regeo', {
      location: '121.4737,31.2304',
      extensions: 'base',
    }, key)
    return { ok: true }
  } catch (err) {
    return gateFailure(err)
  }
}

function renderGate(editing) {
  const gate = document.getElementById('gate')
  const app = document.getElementById('app')
  app.classList.add('hidden')
  gate.classList.remove('hidden')
  gateSubmitting = false

  gate.innerHTML =
    `<div class="gate-card">` +
      `<div class="gate-brand"><span class="gate-brand-badge">一</span><span>一趟 · 网页版</span></div>` +
      `<h1>首次使用，请填写你自己的高德 Key</h1>` +
      `<p class="gate-lead">本页面<strong>不内置任何高德 Key</strong>。请填写你自己的<strong>「Web服务」Key</strong>；Key 只保存在当前浏览器本地，算路时由浏览器直接请求高德官方接口，消耗的是你自己账号的配额。</p>` +

      `<div class="steps-card">` +
        `<div class="steps-title">Key 去哪里申请？</div>` +
        `<ol class="steps">` +
          `<li>` +
            `<div>打开<strong>高德开放平台控制台</strong>（没有账号先注册；个人开发者需完成实名认证）。</div>` +
            `<div><a class="apply-link" id="gateApplyLink" href="${GATE_URL_APPLY}" target="_blank" rel="noopener noreferrer">前往高德控制台申请 Key ↗</a></div>` +
            `<div class="inline-links">注册 / 登录：<a href="${GATE_URL_HOME}" target="_blank" rel="noopener noreferrer">lbs.amap.com ↗</a> · 实名认证：<a href="${GATE_URL_AUTH}" target="_blank" rel="noopener noreferrer">认证页面 ↗</a></div>` +
          `</li>` +
          `<li><div>进入「应用管理 → 我的应用」，点击「创建新应用」（名称随意，例如「一趟」）。</div></li>` +
          `<li><div>在应用右侧点击「添加 Key」，<strong>服务平台必须选择「Web服务」</strong>，不要选「Android 平台」或「Web端(JS API)」。</div></li>` +
          `<li>` +
            `<div>提交后复制生成的 32 位 Key，粘贴到下方输入框。Web服务 Key 不需要填写包名、SHA1 或域名 / IP 白名单。</div>` +
            `<div class="inline-links"><a href="${GATE_URL_DOC}" target="_blank" rel="noopener noreferrer">查看高德官方图文教程 ↗</a></div>` +
          `</li>` +
        `</ol>` +
      `</div>` +

      `<label class="field-label" for="keyInput">高德 Web服务 Key</label>` +
      `<input class="key-input" id="keyInput" type="text" inputmode="latin" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="粘贴 32 位 Web服务 Key">` +
      `<div class="gate-error hidden" id="gateError" role="alert"></div>` +
      `<button type="button" class="primary-btn" id="gateSubmit">保存并测试</button>` +
      `<button type="button" class="text-btn gate-cancel hidden" id="gateCancel">返回（继续使用已保存的 Key）</button>` +
      `<p class="gate-foot">点击「保存并测试」后，会用这个 Key 请求一次高德逆地理编码，验证通过才会进入首页；没有可用 Key 时不会发起算路请求。Key 保存在本机浏览器 localStorage，公用设备使用后可在首页右上角「Key」中清除。</p>` +
    `</div>`

  const input = gate.querySelector('#keyInput')
  const submitBtn = gate.querySelector('#gateSubmit')
  const cancelBtn = gate.querySelector('#gateCancel')
  const errorBox = gate.querySelector('#gateError')

  const showError = (html) => {
    errorBox.innerHTML = html
    errorBox.classList.remove('hidden')
  }

  if (editing) {
    input.value = state.key || ''
    cancelBtn.classList.remove('hidden')
    cancelBtn.addEventListener('click', () => {
      gate.classList.add('hidden')
      gate.innerHTML = ''
      showApp()
    })
  }

  const submit = async () => {
    if (gateSubmitting) return
    errorBox.classList.add('hidden')
    errorBox.innerHTML = ''
    const key = input.value.trim()
    if (!key) {
      showError('请先粘贴高德 Web服务 Key。')
      input.focus()
      return
    }
    if (key.length !== 32) {
      showError(`Key 长度应为 32 位（当前 ${key.length} 位），请检查是否复制完整，注意不要带空格或换行。`)
      input.focus()
      return
    }
    gateSubmitting = true
    submitBtn.disabled = true
    submitBtn.innerHTML = '<span class="spinner spinner-sm"></span>正在验证…'
    const result = await validateKey(key)
    if (!result.ok) {
      gateSubmitting = false
      submitBtn.disabled = false
      submitBtn.textContent = '保存并测试'
      showError(result.html)
      return
    }
    state.key = key
    storeSet(STORAGE_KEY, key)
    gateSubmitting = false
    gate.classList.add('hidden')
    gate.innerHTML = ''
    showApp()
    toast(editing ? 'Key 已更新' : 'Key 验证通过')
  }

  submitBtn.addEventListener('click', submit)
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault()
      submit()
    }
  })
  if (!editing) setTimeout(() => { try { input.focus() } catch (e) { /* ignore */ } }, 60)
}

function openGate({ editing = false } = {}) {
  if (!sharedApi) {
    const gate = document.getElementById('gate')
    document.getElementById('app').classList.add('hidden')
    gate.classList.remove('hidden')
    gate.innerHTML =
      `<div class="gate-card"><div class="gate-brand"><span class="gate-brand-badge">一</span><span>一趟</span></div>` +
      `<div class="gate-error" style="margin-top:16px">页面初始化失败：算法脚本没有加载成功。请重新下载完整的 HTML 文件后再打开。</div></div>`
    return
  }
  renderGate(editing)
}

function showApp() {
  const gate = document.getElementById('gate')
  const app = document.getElementById('app')
  gate.classList.add('hidden')
  app.classList.remove('hidden')
  render()
}

function openKeySettings() {
  const masked = state.key
    ? (state.key.length > 14 ? `${state.key.slice(0, 8)}…${state.key.slice(-4)}` : state.key)
    : '未设置'
  const ov = document.createElement('div')
  ov.className = 'overlay'
  ov.innerHTML =
    `<div class="dialog" role="dialog" aria-modal="true">` +
      `<h2 class="dialog-title">高德 Key</h2>` +
      `<div class="key-mask">${esc(masked)}</div>` +
      `<p class="dialog-text">当前 Key 只保存在这个浏览器的本地存储（localStorage），不会上传到其它地方。更换或清除 Key 不会删除已缓存的路线。</p>` +
      (storageWritable ? '' : `<p class="dialog-note" style="color:var(--red)">当前浏览器限制了本地存储，Key 只在本次打开页面期间有效。</p>`) +
      `<div class="key-links">` +
        `<a href="${GATE_URL_APPLY}" target="_blank" rel="noopener noreferrer">高德控制台（查看 / 申请 Key）↗</a>` +
        `<a href="${GATE_URL_DOC}" target="_blank" rel="noopener noreferrer">申请教程 ↗</a>` +
      `</div>` +
      `<div class="dialog-actions">` +
        `<button type="button" class="text-btn danger-btn" data-a="clear">清除 Key</button>` +
        `<button type="button" class="text-btn" data-a="change">更换 Key</button>` +
        `<button type="button" class="text-btn" data-a="close">关闭</button>` +
      `</div>` +
    `</div>`
  const close = openOverlay(ov, { backdropClose: true })
  ov.querySelector('[data-a="close"]').addEventListener('click', close)
  ov.querySelector('[data-a="change"]').addEventListener('click', () => {
    close()
    openGate({ editing: true })
  })
  ov.querySelector('[data-a="clear"]').addEventListener('click', () => {
    confirmDialog({
      title: '清除 Key',
      message: '清除后需要重新填写并验证 Key 才能继续使用，确定吗？',
      confirmText: '清除',
      danger: true,
      onConfirm: () => {
        close()
        state.key = null
        storeRemove(STORAGE_KEY)
        cancelPlan()
        state.view = 'home'
        state.planView = emptyPlanView()
        resetRoutesUi()
        openGate({ editing: false })
      },
    })
  })
}
