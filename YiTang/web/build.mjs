#!/usr/bin/env node
/**
 * 把 shared 的 Kotlin/JS 产物、样式与页面脚本内联成单个 web/index.html。
 *
 * 用法（先在 YiTang 目录下生成 shared 的 JS 产物）：
 *   .\gradlew.bat :shared:jsNodeProductionLibraryDistribution
 *   node web/build.mjs
 *
 * 无需 npm 安装任何依赖；只需要本机 Node。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const webDir = path.dirname(fileURLToPath(import.meta.url))
const sharedDist = path.resolve(webDir, '../shared/build/dist/js/productionLibrary')
const srcDir = path.join(webDir, 'src')

// 依赖顺序：被依赖的模块在前。Kotlin/JS 的 UMD 包装在浏览器里通过 globalThis 注册。
const sharedFiles = [
  'kotlin-kotlin-stdlib.js',
  'kotlinx-atomicfu.js',
  'kotlinx-coroutines-core.js',
  'kotlinx-serialization-kotlinx-serialization-core.js',
  'kotlinx-serialization-kotlinx-serialization-json.js',
  'kotlin_org_jetbrains_kotlin_kotlin_dom_api_compat.js',
  'YiTang-shared.js',
]

function readRequired(file, hint) {
  if (!fs.existsSync(file)) {
    console.error(`缺少文件：${file}`)
    if (hint) console.error(hint)
    process.exit(1)
  }
  return fs.readFileSync(file, 'utf8')
}

const missing = sharedFiles.filter((name) => !fs.existsSync(path.join(sharedDist, name)))
if (missing.length > 0) {
  console.error(`缺少 shared JS 产物（${missing.join(', ')}）。`)
  console.error('请先在 YiTang 目录运行：')
  console.error('  .\\gradlew.bat :shared:jsNodeProductionLibraryDistribution   （Windows）')
  console.error('  ./gradlew :shared:jsNodeProductionLibraryDistribution       （macOS / Linux）')
  console.error('然后再运行：node web/build.mjs')
  process.exit(1)
}

const sharedBundle = sharedFiles
  .map((name) => {
    let code = fs.readFileSync(path.join(sharedDist, name), 'utf8')
    // 内联后不再有 .map 文件可访问，去掉 sourceMappingURL 以免控制台报 404。
    code = code.replace(/\/\/# sourceMappingURL=.*$/gm, '')
    return code
  })
  .join('\n;\n')

const css = readRequired(path.join(srcDir, 'style.css'))
const appDir = path.join(srcDir, 'app')
const appFiles = fs.readdirSync(appDir).filter((name) => name.endsWith('.js')).sort()
if (appFiles.length === 0) {
  console.error(`缺少网页脚本：${appDir}`)
  process.exit(1)
}
// 所有脚本拼进同一个 IIFE，文件按 01-、02-... 顺序共享作用域。
const appJs =
  "(function () {\n'use strict'\n" +
  appFiles
    .map((name) => `// ---- ${name} ----\n` + fs.readFileSync(path.join(appDir, name), 'utf8'))
    .join('\n;\n') +
  '\n})();\n'
const template = readRequired(path.join(srcDir, 'index.template.html'))

// 防止 JS 字符串里出现 </script> 提前结束内联脚本。
function escapeInlineScript(code) {
  return code.replace(/<\/script/gi, '<\\/script').replace(/\u2028/g, '\\u2028').replace(/\u2029/g, '\\u2029')
}

const html = template
  .replace('/*__APP_CSS__*/', () => css)
  .replace('/*__SHARED_BUNDLE__*/', () => escapeInlineScript(sharedBundle))
  .replace('/*__APP_JS__*/', () => escapeInlineScript(appJs))

const outFile = path.join(webDir, 'index.html')
fs.writeFileSync(outFile, html, 'utf8')

const kb = (Buffer.byteLength(html, 'utf8') / 1024).toFixed(0)
console.log(`已生成单文件网页：${outFile}（${kb} KB）`)
