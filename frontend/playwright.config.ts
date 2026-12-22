import { existsSync } from 'node:fs'
import { join } from 'node:path'
import process from 'node:process'
import { defineConfig } from '@playwright/test'

const chromeInstalled = [
  process.env.PROGRAMFILES,
  process.env['PROGRAMFILES(X86)'],
  process.env.LOCALAPPDATA,
].some(
  root =>
    root && existsSync(join(root, 'Google/Chrome/Application/chrome.exe')),
)

const channel =
  process.platform === 'win32' && !chromeInstalled ? 'msedge' : 'chrome'

export default defineConfig({
  testDir: './tests',
  use: { baseURL: 'http://127.0.0.1:5179', channel },
  webServer: [
    {
      command: 'npm run dev -- --host 127.0.0.1 --port 5179 --strictPort',
      url: 'http://127.0.0.1:5179',
    },
    {
      // GPU가 실제로 켜지지 않도록 제어기 없이 실행하고 테스트에서 전원 요청을 가로챈다.
      command:
        'npm run dev -- --mode gpu --host 127.0.0.1 --port 5180 --strictPort',
      url: 'http://127.0.0.1:5180',
    },
  ],
  projects: [
    { name: 'desktop', use: { viewport: { width: 1440, height: 900 } } },
    {
      name: 'mobile',
      use: { viewport: { width: 390, height: 844 }, isMobile: true },
    },
  ],
})
