// Loaded only by dev.mjs. The production server does not expose these routes.
export function gpuControl(port, launch, idleMs = 10 * 60_000) {
  const host = '127.0.0.1:' + port
  const endpoint = '/__dev/gpu'
  let state = 'off'
  let worker
  let timer

  function expireAfter(ms) {
    clearTimeout(timer)
    timer = setTimeout(stop, ms)
    timer.unref()
  }

  function stop() {
    clearTimeout(timer)
    if (!worker || state === 'stopping') return
    state = 'stopping'
    worker.stdin.end()
  }

  function start() {
    state = 'starting'
    worker = launch()
    let verified = false
    worker.once('ready', () => {
      if (state !== 'starting') return
      state = 'on'
      expireAfter(idleMs)
    })
    worker.once('stopping', () => { state = 'stopping' })
    worker.once('stopped', () => { verified = true })
    worker.on('error', error => {
      if (error.code === 'ENOENT') verified = true
      console.error(error.message)
    })
    worker.once('close', code => {
      clearTimeout(timer)
      worker = undefined
      if (verified) state = code === 0 ? 'off' : 'failed'
      else state = 'unverified'
    })
    expireAfter(10 * 60_000)
  }

  function handle(req, res, next) {
    const send = (status, body = {}) => {
      res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
      res.end(JSON.stringify(body))
    }
    if (req.headers.host !== host) return send(403)
    if (req.url.startsWith('/api/')) {
      if (state !== 'on') return send(503)
      if (req.url === '/api/chat' && req.method === 'POST') expireAfter(idleMs)
      return next()
    }
    if (req.url !== endpoint && !req.url.startsWith(endpoint + '/')) return next()
    if (req.headers['x-beyond-dev'] !== '1') return send(403)
    if (req.method === 'GET' && req.url === endpoint) return send(200, { state })
    if (req.method !== 'POST' || req.headers.origin !== 'http://' + host) return send(403)
    if (req.url === endpoint + '/start') {
      if (!['off', 'failed'].includes(state)) return send(409, { state })
      start()
    } else if (req.url === endpoint + '/stop') {
      stop()
    } else return send(404)
    send(202, { state })
  }
  return { handle, stop }
}
