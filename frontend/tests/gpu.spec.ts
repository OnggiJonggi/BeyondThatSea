import { expect, test } from '@playwright/test'

test('개발 전원 확인, 취소, 시작, 질문 허용, 종료 확인', async ({
  page,
}, info) => {
  let state = 'off'
  let starts = 0
  await page.route('**/__dev/gpu**', async route => {
    const req = route.request()
    expect(req.headers()['x-beyond-dev']).toBe('1')
    if (req.url().endsWith('/start')) {
      expect(req.method()).toBe('POST')
      starts++
      state = 'starting'
    }
    if (req.url().endsWith('/stop')) {
      expect(req.method()).toBe('POST')
      state = 'stopping'
    }
    await route.fulfill({
      json: { state, stage: 'engine', remainingSeconds: 541 },
    })
  })
  await page.route('**/api/session', route =>
    route.fulfill({ json: { messages: [], csrfToken: 'mock' } }),
  )
  await page.goto('http://127.0.0.1:5180')
  const enable = page.getByRole('button', { name: 'L4 켜기' })
  const confirm = page.getByRole('button', { name: '실행하기' })
  const send = page.getByRole('button', { name: '질문 보내기' })
  await expect(enable).toBeVisible()
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({
    path: info.outputPath('control.png'),
    fullPage: true,
  })
  await page.getByRole('textbox').fill('미리 입력한 질문')
  await expect(send).toBeDisabled()
  await enable.click()
  await page.getByRole('button', { name: '취소', exact: true }).click()
  expect(starts).toBe(0)
  await enable.click()
  await confirm.click()
  await page.getByRole('button', { name: '시작 취소' }).click()
  await expect(page.getByRole('status')).toContainText('종료 중')
  state = 'off'
  await enable.click()
  await confirm.click()
  await expect(page.getByRole('status')).toContainText('준비 중')
  await expect(page.getByText('추론 서버 준비')).toBeVisible()
  state = 'on'
  await expect(send).toBeEnabled()
  await expect(page.getByText('자동 종료까지 9:01')).toBeVisible()
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  ).toBe(true)
  await expect(page.getByRole('textbox')).toHaveValue('미리 입력한 질문')
  await page.getByRole('button', { name: 'L4 끄기' }).click()
  await expect(send).toBeDisabled()
  state = 'unverified'
  await expect(page.getByRole('link', { name: 'Modal 확인' })).toBeVisible()
  await expect(enable).toHaveCount(0)
  expect(starts).toBe(2)
})
