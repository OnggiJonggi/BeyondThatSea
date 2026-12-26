import assert from 'node:assert/strict'
import { EventEmitter } from 'node:events'
import { test } from 'node:test'

import { gpuControl } from './control.mjs'

async function fixture(inspect = async () => 0, idleMs = 10) {
  let launches = 0
  const child = new EventEmitter()
  child.stdin = {
    end() {
      child.ended = true
    },
  }

  function launch() {
    launches++
    return child
  }

  const { handle } = gpuControl(5173, launch, inspect, idleMs)

  function call(url = '/__dev/gpu', headers = {}, method = 'POST') {
    const req = {
      url,
      method,
      headers: {
        host: '127.0.0.1:5173',
        origin: 'http://127.0.0.1:5173',
        'x-beyond-dev': '1',
        ...headers,
      },
    }
    const res = {
      writeHead(code) {
        this.code = code
      },
      end(body) {
        Object.assign(this, JSON.parse(body))
      },
    }
    handle(req, res, () => {
      res.code = 200
    })
    return res
  }

  const status = () => call(undefined, {}, 'GET')
  assert.equal(status().state, 'checking')
  await new Promise(resolve => setImmediate(resolve))
  return {
    call,
    child,
    launches: () => launches,
    status,
    state: () => status().state,
  }
}

test('localhost와 IPv4는 실행기를 공유하고 서로 다른 출처의 명령은 거부한다', async () => {
  const { call, state, launches } = await fixture()
  const local = { host: 'localhost:5173', origin: 'http://localhost:5173' }
  const start = '/__dev/gpu/start'
  assert.equal(call('/', local, 'GET').code, 200)
  assert.equal(call('/__dev/gpu', local, 'GET').state, 'off')
  assert.equal(call(start, { host: local.host }).code, 403)
  assert.equal(call(start, { origin: local.origin }).code, 403)
  assert.equal(
    call(start, { host: 'localhost:5174', origin: 'http://localhost:5174' })
      .code,
    403,
  )
  assert.equal(call(start, local).state, 'starting')
  assert.equal(state(), 'starting')
  assert.equal(call('/__dev/gpu/stop', local).state, 'stopping')
  assert.equal(launches(), 1)
})

test('원격 조회 결과를 공유하고 사용 중이거나 상태를 모르면 기동하지 않는다', async () => {
  for (const expected of ['external', 'offline']) {
    let checks = 0
    const { call, state, launches } = await fixture(async () => {
      checks++
      if (expected === 'offline') {
        throw new Error()
      }
      return 1
    })
    assert.equal(state(), expected)
    assert.equal(state(), expected)
    assert.equal(checks, 1)
    assert.equal(call('/__dev/gpu/start').code, 409)
    assert.equal(launches(), 0)
  }
})

test('로컬 전원 요청만 허용하고 중복 기동과 준비 전 채팅을 차단한다', async () => {
  const { call, child, launches, state, status } = await fixture()
  const start = '/__dev/gpu/start'
  for (const headers of [
    { host: 'other' },
    { origin: 'https://other' },
    { 'x-beyond-dev': '' },
  ]) {
    assert.equal(call(start, headers).code, 403)
  }
  assert.equal(call(start, {}, 'GET').code, 403)
  assert.equal(launches(), 0)
  assert.equal(call(start).state, 'starting')
  child.emit('stage', 'engine')
  assert.equal(status().stage, 'engine')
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

test('유휴 시간이 지나면 입력을 닫고 종료 확인 전까지 재기동을 막는다', async () => {
  const { call, child, state, status } = await fixture()
  call('/__dev/gpu/start')
  child.emit('ready')
  assert.equal(call('/api/chat').code, 200)
  assert.equal(status().remainingSeconds, 1)
  await new Promise(resolve => setTimeout(resolve, 30))
  assert.ok(child.ended)
  child.emit('close', 1)
  assert.equal(state(), 'unverified')
  assert.equal(call('/__dev/gpu/start').code, 409)
})

test('마지막 질문 수정도 일반 질문처럼 자동 종료 시각을 연장한다', async t => {
  let now = 0
  t.mock.method(Date, 'now', () => now)
  const { call, child, status } = await fixture(undefined, 600_000)
  call('/__dev/gpu/start')
  child.emit('ready')
  now = 599_000
  call('/api/session', {}, 'GET')
  assert.equal(status().remainingSeconds, 1)
  assert.equal(call('/api/chat/revise').code, 200)
  assert.equal(status().remainingSeconds, 600)
  call('/__dev/gpu/stop')
})
