// 실제 GPU 요금이 발생하므로 inference/run.py --check로 명시한 경우에만 실행한다.
import assert from 'node:assert/strict'
import { Buffer } from 'node:buffer'
import { chromium } from '@playwright/test'

import config from './playwright.config.ts'

async function ask(page, message, turn) {
  const input = page.getByRole('textbox', { name: '질문' })
  await input.fill(message)
  const response = page.waitForResponse(r => r.url().endsWith('/api/chat'), {
    timeout: 370_000,
  })
  const start = Date.now()
  await input.press('Enter')
  const stream = await response
  assert.equal(stream.status(), 200)
  assert.equal(stream.request().postDataJSON().message, message)
  const completed = page
    .getByRole('button', { name: '답변 복사' })
    .nth(turn - 1)
  await completed.or(page.getByRole('alert')).waitFor({ timeout: 370_000 })
  const events = await page.evaluate(() => window.chatStream)
  assert.doesNotMatch(events, /event:\s*error|<\|(?:channel|start)\|>/)
  assert.match(events, /event:\s*done/)
  const tokenEvents = events.match(/event:\s*token/g)?.length ?? 0
  assert.ok(tokenEvents > 0)
  console.log({ turn, tokenEvents, elapsedMs: Date.now() - start })
  return page
    .getByRole('article')
    .nth(turn - 1)
    .innerText()
}

const browser = await chromium.launch({ channel: config.use.channel })
try {
  const page = await browser.newPage({ baseURL: 'http://127.0.0.1:8080' })
  // Chrome DevTools가 SSE 응답 본문을 버릴 수 있어 페이지에서 복제본을 읽는다.
  await page.addInitScript(() => {
    const original = window.fetch
    window.fetch = async (...args) => {
      const response = await original(...args)
      if (response.url.endsWith('/api/chat')) {
        window.chatStream = response.clone().text()
      }
      return response
    }
  })
  await page.goto('/')
  const restart = page.getByRole('button', { name: '새 대화 시작' })
  await page.locator('input[type=file]').setInputFiles({
    name: 'sample.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from('도시,코드\n서울,BTS732\n부산,BTS191'),
  })
  await page.getByText('sample.csv', { exact: true }).waitFor()
  const first = await ask(
    page,
    '  첨부 표의 첫 번째 데이터 행에서\n도시 이름만 답해 주세요.  ',
    1,
  )
  assert.match(first, /서울/)
  await page.reload()
  const answers = page.getByRole('article')
  assert.equal(await answers.first().innerText(), first)
  const second = await ask(
    page,
    '방금 답한 도시의 코드를 표에서 찾아 코드만 답해 주세요.',
    2,
  )
  assert.match(second, /BTS732/)
  await restart.click()
  await answers.first().waitFor({ state: 'detached' })
  const session = await (await page.request.get('/api/session')).json()
  assert.deepEqual(session.messages, [])
  console.log('CSV, reload, follow-up and new session OK.')
} finally {
  await browser.close()
}
