import fs from 'node:fs'
import path from 'node:path'

/**
 * Context window for the phone status bar.
 *
 * The size belongs to this session's model. A `summary.json` `context_window`
 * wins when that model offers it (`context_windows`, or the single window in
 * the catalog or config.toml). Otherwise use the model's config.toml window,
 * then the catalog default. A session signal is only for a model neither
 * source knows. Never reuse another model's number or a fixed 500k.
 */

export function loadGrokContextSources(grokHome) {
  return {
    config: parseGrokConfig(readText(path.join(grokHome, 'config.toml'))),
    catalog: parseModelsCache(readText(path.join(grokHome, 'models_cache.json'))),
  }
}

function readText(file) {
  try {
    return fs.readFileSync(file, 'utf8')
  } catch {
    return ''
  }
}

export function parseGrokConfig(raw) {
  const config = {
    defaultModel: '',
    sessionCompactAt: 0,
    models: {},
  }
  if (!raw) return config
  let section = null
  for (const line of String(raw).split(/\r?\n/)) {
    const trimmed = stripComment(line).trim()
    if (!trimmed) continue
    const header = trimmed.match(/^\[([^\]]+)]$/)
    if (header) {
      section = parseSection(header[1].trim())
      if (section?.kind === 'model' && !config.models[section.id]) {
        config.models[section.id] = {}
      }
      continue
    }
    const kv = trimmed.match(/^([A-Za-z0-9_]+)\s*=\s*(.+)$/)
    if (!kv || !section) continue
    const key = kv[1]
    const value = parseScalar(kv[2].trim())
    if (section.kind === 'models' && key === 'default' && typeof value === 'string') {
      config.defaultModel = value
    } else if (section.kind === 'session' && key === 'auto_compact_threshold_percent') {
      config.sessionCompactAt = positive(value)
    } else if (section.kind === 'model') {
      const model = config.models[section.id]
      if (key === 'context_window') model.contextWindow = positive(value)
      if (key === 'auto_compact_threshold_percent') model.compactAt = positive(value)
    }
  }
  return config
}

export function parseModelsCache(raw) {
  const catalog = {}
  if (!raw) return catalog
  let data
  try {
    data = JSON.parse(raw)
  } catch {
    return catalog
  }
  const models = data?.models
  if (!models || typeof models !== 'object') return catalog
  for (const [id, row] of Object.entries(models)) {
    const info = row?.info || row || {}
    const contextWindow = positive(info.context_window)
    const contextWindows = windowList(info.context_windows)
    const compactAt = positive(info.auto_compact_threshold_percent)
    if (!contextWindow && !compactAt && contextWindows.length === 0) continue
    catalog[id] = { contextWindow, compactAt, contextWindows }
  }
  return catalog
}

export function pickModelId({ summaryModel, signalsModel, defaultModel } = {}) {
  return firstText(summaryModel) || firstText(signalsModel) || firstText(defaultModel) || ''
}

export function resolveContext({
  modelId = '',
  used = 0,
  compactionCount = 0,
  signalsWindow = 0,
  sessionWindow = 0,
  sources,
} = {}) {
  const config = sources?.config || parseGrokConfig('')
  const catalog = sources?.catalog || {}
  const id = pickModelId({
    summaryModel: modelId,
    defaultModel: config.defaultModel,
  })
  const modelCfg = config.models[id] || {}
  const catalogEntry = lookupCatalog(catalog, id)
  const offered = offeredWindows(modelCfg, catalogEntry)
  const window =
    chosenSessionWindow(sessionWindow, offered) ||
    positive(modelCfg.contextWindow) ||
    positive(catalogEntry?.contextWindow) ||
    positive(signalsWindow) ||
    0
  const compactAt =
    positive(config.sessionCompactAt) ||
    positive(modelCfg.compactAt) ||
    positive(catalogEntry?.compactAt) ||
    85
  const usedN = Number(used) || 0
  const percent = window > 0 ? Math.round((usedN / window) * 100) : 0
  return {
    modelId: id,
    used: usedN,
    window,
    percent,
    compactAt,
    compactionCount: Number(compactionCount) || 0,
  }
}

function offeredWindows(modelCfg, catalogEntry) {
  return windowList([
    ...(catalogEntry?.contextWindows || []),
    catalogEntry?.contextWindow,
    modelCfg.contextWindow,
  ])
}

function chosenSessionWindow(sessionWindow, offered) {
  const chosen = positive(sessionWindow)
  if (!chosen) return 0
  if (offered.length === 0) return chosen
  return offered.includes(chosen) ? chosen : 0
}

function windowList(raw) {
  if (!Array.isArray(raw)) return []
  const out = []
  for (const item of raw) {
    const n = positive(item)
    if (n && !out.includes(n)) out.push(n)
  }
  return out
}

function lookupCatalog(catalog, id) {
  if (!id) return null
  if (catalog[id]) return catalog[id]
  if (id.endsWith('-build')) {
    const base = id.slice(0, -'-build'.length)
    if (catalog[base]) return catalog[base]
  }
  return null
}

function parseSection(inner) {
  if (inner === 'models') return { kind: 'models' }
  if (inner === 'session') return { kind: 'session' }
  const model = inner.match(/^model\.(?:"([^"]+)"|'([^']+)'|(.+))$/)
  if (model) return { kind: 'model', id: model[1] || model[2] || model[3] }
  return { kind: 'other' }
}

function stripComment(line) {
  let quote = null
  for (let i = 0; i < line.length; i += 1) {
    const c = line[i]
    if (quote) {
      if (c === quote) quote = null
      continue
    }
    if (c === '"' || c === "'") {
      quote = c
      continue
    }
    if (c === '#') return line.slice(0, i)
  }
  return line
}

function parseScalar(raw) {
  if (
    (raw.startsWith('"') && raw.endsWith('"')) ||
    (raw.startsWith("'") && raw.endsWith("'"))
  ) {
    return raw.slice(1, -1)
  }
  if (/^-?\d+$/.test(raw)) return Number(raw)
  return raw
}

function positive(value) {
  const n = Number(value)
  return Number.isFinite(n) && n > 0 ? n : 0
}

function firstText(value) {
  const text = String(value || '').trim()
  return text
}
