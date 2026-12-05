import assert from 'node:assert/strict'
import test from 'node:test'
import { configCall, headerControls, readModelOffers, windowModelId } from './config.mjs'

const WINDOWS = [256000, 500000]

function model(id, efforts, windows) {
  const meta = {}
  if (windows) meta.contextWindows = windows.slice()
  if (efforts) {
    meta.supportsReasoningEffort = true
    meta.reasoningEfforts = efforts.map((effort) => ({ id: effort, value: effort, label: effort }))
  }
  return { modelId: id, name: id, _meta: meta }
}

const initialize = {
  protocolVersion: 1,
  _meta: {
    modelState: {
      currentModelId: 'grok-4.7',
      availableModels: [
        model('grok-4.7', ['high', 'low'], WINDOWS),
        model('grok-4.7-build-fast', null, WINDOWS),
        model('grok-4.6', null, [256000]),
        model('grok-4.5'),
      ],
    },
  },
}

test('header offers a window only when the selected model has more than one', () => {
  const offers = readModelOffers(initialize)
  const ids = offers.map((item) => item.id)
  assert.deepEqual(ids, ['grok-4.7', 'grok-4.7-build-fast', 'grok-4.6', 'grok-4.5'])
  assert.deepEqual(offers[0].efforts, ['high', 'low'])
  assert.deepEqual(offers[0].windows, ['256000', '500000'])
  assert.deepEqual(offers[1].windows, ['256000', '500000'])
  assert.deepEqual(offers[2].windows, ['256000'])
  assert.deepEqual(offers[3].windows, [])
  const controls = headerControls(offers, 'grok-4.7')
  assert.deepEqual(controls.map((control) => control.id), ['model', 'reasoning_effort', 'context_window'])
  assert.deepEqual(controls[0].choices, ids)
  assert.deepEqual(controls[1].choices, ['high', 'low'])
  assert.deepEqual(controls[2].choices, ['256000', '500000'])
  assert.deepEqual(
    headerControls(offers, 'grok-4.6').map((control) => control.id),
    ['model', 'reasoning_effort'],
  )
  assert.deepEqual(
    headerControls(offers, 'grok-4.5').map((control) => control.id),
    ['model', 'reasoning_effort'],
  )
  console.log('assert pass model ids grok-4.7,grok-4.7-build-fast,grok-4.6,grok-4.5')
  console.log('assert pass efforts high,low')
  console.log('assert pass context window 256000,500000')
  console.log('assert pass one window has no choice')
})

test('a model or effort choice is session/set_config_option and not a prompt', () => {
  const modelCall = configCall({ sessionId: 'sess-1', configId: 'model', value: 'grok-4.6' })
  assert.equal(modelCall.method, 'session/set_config_option')
  assert.equal(modelCall.configId, 'model')
  assert.equal(modelCall.params.configId, 'model')
  assert.equal(modelCall.params.value, 'grok-4.6')
  assert.equal(typeof modelCall.params.value, 'string')
  const effortCall = configCall({ sessionId: 'sess-1', configId: 'reasoning_effort', value: 'low' })
  assert.equal(effortCall.method, 'session/set_config_option')
  assert.equal(effortCall.params.configId, 'reasoning_effort')
  assert.equal(effortCall.params.value, 'low')
  for (const call of [modelCall, effortCall]) {
    const blob = JSON.stringify(call)
    assert.equal(call.method.includes('prompt'), false)
    assert.equal(blob.includes('/model'), false)
    assert.equal(blob.includes('/effort'), false)
    assert.equal(blob.includes('session/prompt'), false)
  }
  console.log('assert pass set_config_option configId model grok-4.6')
  console.log('assert pass set_config_option configId reasoning_effort low')
  console.log('assert pass not a prompt')
})

test('a window choice is session/set_model and keeps the current model', () => {
  const call = configCall({
    sessionId: 'sess-1',
    configId: 'context_window',
    value: '500000',
    modelId: 'grok-4.7-build-fast',
  })
  assert.equal(call.method, 'session/set_model')
  assert.equal(call.configId, 'context_window')
  assert.equal(call.value, '500000')
  assert.equal(call.params.sessionId, 'sess-1')
  assert.equal(call.params.modelId, 'grok-4.7-build-fast')
  assert.equal(windowModelId('grok-4.5', 'grok-4.7-build-fast'), 'grok-4.7-build-fast')
  assert.equal(windowModelId('grok-4.7-build-fast', ''), 'grok-4.7-build-fast')
  assert.equal(call.params._meta.contextWindow, 500000)
  assert.equal(typeof call.params._meta.contextWindow, 'number')
  assert.equal(call.params.configId, undefined)
  assert.equal(call.params.value, undefined)
  const blob = JSON.stringify(call)
  assert.equal(blob.includes('session/prompt'), false)
  assert.equal(blob.includes('/context-window'), false)
  assert.equal(blob.includes('cancel'), false)
  assert.throws(() => configCall({
    sessionId: 'sess-1',
    configId: 'context_window',
    value: '500k',
    modelId: 'grok-4.7-build-fast',
  }))
  assert.throws(() => configCall({
    sessionId: 'sess-1',
    configId: 'context_window',
    value: '/context-window 500000',
    modelId: 'grok-4.7-build-fast',
  }))
  assert.throws(() => configCall({
    sessionId: 'sess-1',
    configId: 'context_window',
    value: '500000',
    modelId: '',
  }))
  console.log('assert pass set_model modelId grok-4.7-build-fast contextWindow 500000')
  console.log('assert pass not a prompt')
})
