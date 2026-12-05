import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parseGrokConfig, parseModelsCache, pickModelId, resolveContext } from './context.mjs'

const toml = `
[models]
default = "grok-4.7"

[session]
# left unset on purpose in the real file; this fixture sets nothing here

[model."grok-4.5"]
name = "Grok 4.5"
context_window = 500000

[model.local-llm]
context_window = 128000
auto_compact_threshold_percent = 70
`

const cache = JSON.stringify({
  models: {
    'grok-4.7': {
      info: {
        context_window: 256000,
        context_windows: [256000, 500000],
        auto_compact_threshold_percent: 80,
      },
    },
    'grok-4.5': { info: { context_window: 256000, auto_compact_threshold_percent: 80 } },
    'grok-4.6': { info: { context_window: 256000, auto_compact_threshold_percent: 80 } },
  },
})

function sources() {
  return { config: parseGrokConfig(toml), catalog: parseModelsCache(cache) }
}

test('default model uses the catalog window, not another model 500k line', () => {
  const ctx = resolveContext({
    modelId: 'grok-4.7',
    used: 128000,
    signalsWindow: 500000,
    sources: sources(),
  })
  assert.equal(ctx.window, 256000)
  assert.equal(ctx.percent, 50)
  assert.equal(ctx.compactAt, 80)
})

test('session context_window selects an offered window instead of the catalog default', () => {
  const ctx = resolveContext({
    modelId: 'grok-4.7',
    used: 250000,
    sessionWindow: 500000,
    signalsWindow: 500000,
    sources: sources(),
  })
  assert.equal(ctx.window, 500000)
  assert.equal(ctx.percent, 50)
})

test('session context_window from another model does not replace this model', () => {
  const ctx = resolveContext({
    modelId: 'local-llm',
    used: 64000,
    sessionWindow: 500000,
    signalsWindow: 500000,
    sources: sources(),
  })
  assert.equal(ctx.window, 128000)
  assert.equal(ctx.percent, 50)
})

test('serving id can select a window the base model offers', () => {
  const ctx = resolveContext({
    modelId: 'grok-4.7-build',
    sessionWindow: 500000,
    sources: sources(),
  })
  assert.equal(ctx.window, 500000)
})

test('unknown model uses the session window before a different signal', () => {
  const ctx = resolveContext({
    modelId: 'mystery',
    used: 1000,
    sessionWindow: 200000,
    signalsWindow: 100000,
    sources: sources(),
  })
  assert.equal(ctx.window, 200000)
})

test('explicit context_window applies only to that model', () => {
  const ctx = resolveContext({
    modelId: 'grok-4.5',
    used: 128000,
    signalsWindow: 256000,
    sources: sources(),
  })
  assert.equal(ctx.window, 500000)
  assert.equal(ctx.percent, 26)
})

test('stale signals do not override the selected model', () => {
  const ctx = resolveContext({
    modelId: pickModelId({
      summaryModel: 'grok-4.7',
      signalsModel: 'grok-4.6',
      defaultModel: 'grok-4.5',
    }),
    used: 239134,
    signalsWindow: 500000,
    sources: sources(),
  })
  assert.equal(ctx.modelId, 'grok-4.7')
  assert.equal(ctx.window, 256000)
  assert.equal(ctx.percent, 93)
})

test('custom model outside the catalog uses its own config window', () => {
  const ctx = resolveContext({
    modelId: 'local-llm',
    used: 64000,
    signalsWindow: 500000,
    sources: sources(),
  })
  assert.equal(ctx.window, 128000)
  assert.equal(ctx.compactAt, 70)
  assert.equal(ctx.percent, 50)
})

test('unknown model falls back to the session signal, never a fixed 500k', () => {
  const withSignal = resolveContext({
    modelId: 'mystery',
    used: 1000,
    signalsWindow: 200000,
    sources: sources(),
  })
  assert.equal(withSignal.window, 200000)
  const none = resolveContext({
    modelId: 'mystery',
    used: 1000,
    sources: sources(),
  })
  assert.equal(none.window, 0)
  assert.equal(none.percent, 0)
})

test('session compact threshold overrides the model catalog', () => {
  const config = parseGrokConfig(`${toml}\n[session]\nauto_compact_threshold_percent = 90\n`)
  const ctx = resolveContext({
    modelId: 'grok-4.7',
    sources: { config, catalog: parseModelsCache(cache) },
  })
  assert.equal(ctx.compactAt, 90)
  assert.equal(ctx.window, 256000)
})

test('serving id grok-4.7-build uses the grok-4.7 catalog row', () => {
  const ctx = resolveContext({
    modelId: 'grok-4.7-build',
    sources: sources(),
  })
  assert.equal(ctx.window, 256000)
  assert.equal(ctx.compactAt, 80)
})

test('empty config does not invent 500k', () => {
  const ctx = resolveContext({
    modelId: 'grok-4.7',
    sources: { config: parseGrokConfig(''), catalog: parseModelsCache(cache) },
  })
  assert.equal(ctx.window, 256000)
})
