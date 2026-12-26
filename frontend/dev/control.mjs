// 운영 서버에 전원 API가 노출되지 않도록 dev.mjs에서만 등록한다.
export function gpuControl(port, launch, inspectGpu, idleMs = 10 * 60_000) {
  const hosts = new Set([`127.0.0.1:${port}`, `localhost:${port}`])
  const endpoint = '/__dev/gpu'
  let state = 'checking'
  let stage
  let deadline
  let nextCheck = 0
  let checking = false
  let worker
  let timer

  // 유휴 GPU를 깨우지 않도록 /health 대신 Modal 통계 조회 결과를 탭 간에 공유한다.
  async function refresh() {
    if (
      worker ||
      checking ||
      state === 'unverified' ||
      Date.now() < nextCheck
    ) {
      return
    }
    checking = true
    const idleState = state === 'failed' ? 'failed' : 'off'
    try {
      const count = await inspectGpu()
      if (!worker) {
        state = count === 0 ? idleState : 'external'
      }
    } catch {
      if (!worker) {
        state = 'offline'
      }
    } finally {
      checking = false
      nextCheck = Date.now() + (state === 'off' ? 30_000 : 10_000)
    }
  }

  function expireAfter(ms) {
    deadline = Date.now() + ms
    clearTimeout(timer)
    timer = setTimeout(stop, ms)
    timer.unref()
  }

  function stop() {
    clearTimeout(timer)
    if (!worker || state === 'stopping') {
      return
    }
    state = 'stopping'
    worker.stdin.end()
  }

  function start() {
    state = 'starting'
    stage = undefined
    worker = launch()
    worker.on('stage', value => {
      stage = value
    })
    let verified = false
    worker.once('ready', () => {
      if (state !== 'starting') {
        return
      }
      state = 'on'
      expireAfter(idleMs)
    })
    worker.once('stopping', () => {
      state = 'stopping'
    })
    worker.once('stopped', () => {
      verified = true
    })
    worker.on('error', error => {
      if (error.code === 'ENOENT') {
        verified = true
      }
      console.error(error.message)
    })
    worker.once('close', code => {
      clearTimeout(timer)
      worker = undefined
      nextCheck = 0
      if (verified) {
        state = code === 0 ? 'off' : 'failed'
      } else {
        state = 'unverified'
      }
    })
    expireAfter(10 * 60_000)
  }

  function handle(req, res, next) {
    function send(status, body = {}) {
      res.writeHead(status, {
        'Content-Type': 'application/json',
        'Cache-Control': 'no-store',
      })
      res.end(JSON.stringify(body))
    }
    const host = req.headers.host
    if (!hosts.has(host)) {
      return send(403)
    }
    if (req.url.startsWith('/api/')) {
      if (state !== 'on') {
        return send(503)
      }
      if (
        req.method === 'POST' &&
        ['/api/chat', '/api/chat/revise'].includes(req.url.split('?')[0])
      ) {
        expireAfter(idleMs)
      }
      return next()
    }
    if (req.url !== endpoint && !req.url.startsWith(`${endpoint}/`)) {
      return next()
    }
    if (req.headers['x-beyond-dev'] !== '1') {
      return send(403)
    }
    if (req.method === 'GET' && req.url === endpoint) {
      void refresh()
      return send(200, {
        state,
        stage: state === 'starting' ? stage : undefined,
        remainingSeconds:
          state === 'on'
            ? Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
            : undefined,
      })
    }
    if (req.method !== 'POST' || req.headers.origin !== `http://${host}`) {
      return send(403)
    }
    if (req.url === `${endpoint}/start`) {
      if (!['off', 'failed'].includes(state)) {
        return send(409, { state })
      }
      start()
    } else if (req.url === `${endpoint}/stop`) {
      stop()
    } else {
      return send(404)
    }
    send(202, { state })
  }

  return { handle, stop }
}
