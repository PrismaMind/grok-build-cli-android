/**
 * Model, reasoning-effort, and context-window offers from ACP modelState.
 * Model and effort use session/set_config_option.
 * A window uses session/set_model with the current model and _meta.contextWindow.
 * That call does not cancel the running turn.
 */

function asObject(value) {
  return value && typeof value === 'object' && !Array.isArray(value) ? value : null
}

export function modelStateOf(payload) {
  const root = asObject(payload)
  if (!root) return null
  if (Array.isArray(root.availableModels) || Array.isArray(root.available_models)) return root
  const meta = asObject(root._meta) || asObject(root.meta)
  if (meta && asObject(meta.modelState)) return meta.modelState
  if (asObject(root.modelState)) return root.modelState
  return null
}

function modelEntries(state) {
  if (Array.isArray(state.availableModels)) return state.availableModels
  if (Array.isArray(state.available_models)) return state.available_models
  return []
}

function modelMeta(model) {
  return asObject(model._meta) || asObject(model.meta) || {}
}

function effortId(item) {
  if (typeof item === 'string') return item.trim()
  const obj = asObject(item)
  if (!obj) return ''
  const id = obj.id || obj.value
  return typeof id === 'string' ? id.trim() : ''
}

function effortsOf(model) {
  const meta = modelMeta(model)
  if (meta.supportsReasoningEffort === false) return []
  const raw = meta.reasoningEfforts || meta.reasoning_efforts
  if (!Array.isArray(raw)) return []
  const out = []
  for (const item of raw) {
    const id = effortId(item)
    if (!id || id.startsWith('/')) continue
    if (!out.includes(id)) out.push(id)
  }
  return out
}

function windowToken(item) {
  if (typeof item === 'number' && Number.isSafeInteger(item) && item > 0) return String(item)
  if (typeof item === 'string' && /^[1-9][0-9]*$/.test(item)) return item
  return ''
}

function windowsOf(model) {
  const meta = modelMeta(model)
  const raw = meta.contextWindows || meta.context_windows
  if (!Array.isArray(raw)) return []
  const out = []
  for (const item of raw) {
    const token = windowToken(item)
    if (!token || out.includes(token)) continue
    out.push(token)
  }
  return out
}

export function readModelOffers(payload) {
  const state = modelStateOf(payload)
  if (!state) return []
  const offers = []
  for (const model of modelEntries(state)) {
    const obj = asObject(model)
    if (!obj) continue
    const id = String(obj.modelId || obj.model_id || obj.id || '').trim()
    if (!id) continue
    offers.push({
      id,
      name: typeof obj.name === 'string' && obj.name.trim() ? obj.name.trim() : id,
      efforts: effortsOf(obj),
      windows: windowsOf(obj),
    })
  }
  return offers
}

export function headerControls(models, selectedModelId) {
  const list = Array.isArray(models) ? models : []
  const selected = list.find((model) => model && model.id === selectedModelId) || null
  const controls = [
    { id: 'model', choices: list.map((model) => model.id) },
    { id: 'reasoning_effort', choices: selected ? selected.efforts.slice() : [] },
  ]
  const windows = selected && Array.isArray(selected.windows) ? selected.windows : []
  if (windows.length > 1) {
    controls.push({ id: 'context_window', choices: windows.slice() })
  }
  return controls
}

/** The session's current model wins, so a window change does not switch models. */
export function windowModelId(requested, running) {
  const live = String(running || '').trim()
  if (live && !live.startsWith('/')) return live
  return String(requested || '').trim()
}

export function configCall({ sessionId, configId, value, modelId }) {
  const id = String(configId || '')
  const picked = String(value || '').trim()
  if (!picked || picked.startsWith('/')) throw new Error('bad config value')
  if (id === 'model' || id === 'reasoning_effort') {
    return {
      method: 'session/set_config_option',
      configId: id,
      value: picked,
      params: {
        sessionId: String(sessionId || ''),
        configId: id,
        value: picked,
      },
    }
  }
  if (id === 'context_window') {
    const model = String(modelId || '').trim()
    if (!model || model.startsWith('/')) throw new Error('modelId required')
    if (!/^[1-9][0-9]*$/.test(picked)) throw new Error('bad config value')
    const contextWindow = Number(picked)
    if (!Number.isSafeInteger(contextWindow)) throw new Error('bad config value')
    return {
      method: 'session/set_model',
      configId: id,
      value: picked,
      params: {
        sessionId: String(sessionId || ''),
        modelId: model,
        _meta: { contextWindow },
      },
    }
  }
  throw new Error('unsupported configId')
}
