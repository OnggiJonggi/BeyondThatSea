import { execFile, spawn } from 'node:child_process'
import { createInterface } from 'node:readline'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import { createServer } from 'vite'

import { gpuControl } from './dev/control.mjs'

const port = 5173
const cwd = fileURLToPath(new URL('../', import.meta.url))
const args = ['-X', 'utf8', '-u', 'inference/dev.py']
const stagePrefix = 'BTS_STAGE '

async function inspectGpu() {
  const { stdout } = await promisify(execFile)(
    'python',
    [...args, '--status'],
    {
      cwd,
      windowsHide: true,
      timeout: 20_000,
    },
  )
  const count = JSON.parse(stdout)
  if (!Number.isInteger(count) || count < 0) {
    throw new Error('Invalid container count')
  }
  return count
}

function startWorker() {
  const worker = spawn('python', args, {
    cwd,
    stdio: ['pipe', 'pipe', 'inherit'],
    windowsHide: true,
  })
  createInterface({ input: worker.stdout }).on('line', line => {
    if (line.startsWith(stagePrefix)) {
      worker.emit('stage', line.slice(stagePrefix.length))
    } else if (line === 'BTS_READY') {
      worker.emit('ready')
    } else if (line === 'BTS_STOPPING') {
      worker.emit('stopping')
    } else if (line === 'BTS_STOPPED' || line === 'BTS_NOT_STARTED') {
      worker.emit('stopped')
    } else {
      console.log(line)
    }
  })
  return worker
}

const control = gpuControl(port, startWorker, inspectGpu)
const server = await createServer({
  mode: 'gpu',
  server: {
    host: '127.0.0.1',
    port,
    strictPort: true,
    cors: false,
    headers: { 'X-Frame-Options': 'DENY' },
  },
  plugins: [
    {
      name: 'local-l4-control',
      configureServer(server) {
        server.middlewares.use(control.handle)
        server.httpServer.once('close', control.stop)
      },
    },
  ],
})
await server.listen()
server.printUrls()
console.log(`  Local: http://localhost:${port}/`)
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, async () => {
    control.stop()
    await server.close()
  })
}
