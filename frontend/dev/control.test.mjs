import { test } from 'node:test'
import assert from 'node:assert/strict'
import { EventEmitter } from 'node:events'
import { gpuControl } from './control.mjs'

function fixture() {
  let launches = 0
  const child = new EventEmitter()
  child.stdin = { end() { child.ended = true } }
  const { handle } = gpuControl(5173, () => { launches++; return child }, 10)
  function call(url = '/__dev/gpu', headers = {}, method = 'POST') {
    const req = {
      url, method,
      headers: { host: '127.0.0.1:5173', origin: 'http://127.0.0.1:5173', 'x-beyond-dev': '1', ...headers },
    }
    const res = { writeHead(code) { this.code = code }, end(body) { this.state = JSON.parse(body).state } }
    handle(req, res, () => { res.code = 200 })
    return res
  }
  return { call, child, launches: () => launches, state: () => call(undefined, {}, 'GET').state }
}

test('local origin and explicit request required, no duplicate child, no chat until ready', () => {
  const { call, child, launches, state } = fixture()
  const start = '/__dev/gpu/start'
  for (const headers of [{ host: 'other' }, { origin: 'https://other' }, { 'x-beyond-dev': '' }]) {
    assert.equal(call(start, headers).code, 403)
  }
  assert.equal(call(start, {}, 'GET').code, 403)
  assert.equal(launches(), 0)
  assert.equal(call(start).state, 'starting')
  assert.equal(call(start).code, 409)
  assert.equal(launches(), 1)
  assert.equal(call('/api/chat').code, 503)
  assert.equal(call('/__dev/gpu/stop').state, 'stopping')
  child.emit('ready')
  assert.equal(state(), 'stopping')
  child.emit('stopped')
  child.emit('close', 0)
  assert.equal(state(), 'off')
})

test('idle timeout closes stdin, missing confirmation blocks a new rental', async () => {
  const { call, child, state } = fixture()
  call('/__dev/gpu/start')
  child.emit('ready')
  assert.equal(call('/api/chat').code, 200)
  await new Promise(resolve => setTimeout(resolve, 30))
  assert.ok(child.ended)
  child.emit('close', 1)
  assert.equal(state(), 'unverified')
  assert.equal(call('/__dev/gpu/start').code, 409)
})
