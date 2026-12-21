import { spawn } from 'node:child_process'
import { createInterface } from 'node:readline'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'
import { gpuControl } from './dev/control.mjs'

const port = 5173
function startWorker() {
  const worker = spawn('python', ['-X', 'utf8', '-u', 'inference/dev.py'], {
    cwd: fileURLToPath(new URL('../', import.meta.url)),
    stdio: ['pipe', 'pipe', 'inherit'],
    windowsHide: true,
  })
  createInterface({ input: worker.stdout }).on('line', line => {
    if (line === 'BTS_READY') worker.emit('ready')
    else if (line === 'BTS_STOPPING') worker.emit('stopping')
    else if (line === 'BTS_STOPPED' || line === 'BTS_NOT_STARTED') worker.emit('stopped')
    else console.log(line)
  })
  return worker
}

const control = gpuControl(port, startWorker)
const server = await createServer({
  mode: 'gpu',
  server: {
    host: '127.0.0.1', port, strictPort: true, cors: false,
    headers: { 'X-Frame-Options': 'DENY' },
  },
  plugins: [{
    name: 'local-l4-control',
    configureServer(server) {
      server.middlewares.use(control.handle)
      server.httpServer.once('close', control.stop)
    },
  }],
})
await server.listen()
server.printUrls()
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, async () => {
    control.stop()
    await server.close()
  })
}
