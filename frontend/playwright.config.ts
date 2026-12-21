import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './tests',
  use: { baseURL: 'http://127.0.0.1:5179', channel: 'chrome' },
  webServer: [{
    command: 'npm run dev -- --host 127.0.0.1 --port 5179 --strictPort',
    url: 'http://127.0.0.1:5179',
  }, {
    // No controller is registered here. All power responses are intercepted by tests.
    command: 'npm run dev -- --mode gpu --host 127.0.0.1 --port 5180 --strictPort',
    url: 'http://127.0.0.1:5180',
  }],
  projects: [
    { name: 'desktop', use: { viewport: { width: 1440, height: 900 } } },
    { name: 'mobile', use: { viewport: { width: 390, height: 844 }, isMobile: true } },
  ],
})
