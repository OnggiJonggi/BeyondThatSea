// Explicitly invoked by inference/run.py --check. This test uses a real, billed GPU.
import assert from 'node:assert/strict'
import { chromium } from '@playwright/test'

const browser = await chromium.launch({ channel: 'chrome' })
try {
  const page = await browser.newPage({ baseURL: 'http://127.0.0.1:8080' })
  // Chrome DevTools may discard event-stream bodies. Observe a clone in the page.
  await page.addInitScript(() => {
    const original = window.fetch
    window.fetch = async (...args) => {
      const response = await original(...args)
      if (response.url.endsWith('/api/chat')) window.chatStream = response.clone().text()
      return response
    }
  })
  await page.goto('/')
  const input = page.getByRole('textbox', { name: '질문' })
  const restart = page.getByRole('button', { name: '새 대화 시작' })
  const message = '  대한민국의 수도는 어디인가요?\n한국어 한 문장으로 대답해 주세요.  '
  await input.fill(message)
  const response = page.waitForResponse(r => r.url().endsWith('/api/chat'), { timeout: 370_000 })
  const start = Date.now()
  await input.press('Enter')
  const stream = await response
  assert.equal(stream.status(), 200)
  assert.equal(stream.request().postDataJSON().message, message)
  await restart.waitFor({ timeout: 370_000 })
  const elapsed = Date.now() - start
  const events = await page.evaluate(() => window.chatStream)
  assert.doesNotMatch(events, /event:\s*error|<\|(?:channel|start)\|>/)
  assert.match(events, /event:\s*done/)
  const count = events.match(/event:\s*token/g)?.length ?? 0
  const answer = await page.getByRole('article').innerText()
  assert.match(answer, /서울/)
  console.log({ answer, tokenEvents: count, elapsedMs: elapsed })
  assert.ok(count > 0)
  const session = await (await page.request.get('/api/session')).json()
  assert.equal(session.used, true)
  const duplicate = await page.request.post('/api/chat', {
    data: { message }, headers: { 'X-CSRF-TOKEN': session.csrfToken },
  })
  assert.equal(duplicate.status(), 409)
  await page.reload()
  await restart.click()
  await input.waitFor()
  console.log('Duplicate rejected (409), reload and new session OK.')
} finally {
  await browser.close()
}
