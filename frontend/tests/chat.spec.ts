import { expect, test } from '@playwright/test'

test('원문 전송과 답변 표시, 새로고침 후 재질문 차단 및 새 대화', async ({
  page,
}, info) => {
  let used = false
  const messages: string[] = []
  const question = '  예시 질문\n\n봄 & 여름 <example>  '
  await page.route('**/api/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (req.method() === 'POST') {
      expect(req.headers()['x-csrf-token']).toBe('mock')
    }
    if (path === '/api/chat') {
      used = true
      messages.push(req.postDataJSON().message)
      return route.fulfill({
        contentType: 'text/event-stream',
        body: [
          'event: token\ndata: {"text":"**봄**과 "}',
          'event: token\ndata: {"text":"여름입니다. ![이미지](https://example.invalid/p.png)"}',
          'event: done\ndata: {}',
          '',
        ].join('\n\n'),
      })
    }
    if (path === '/api/session/new') {
      used = false
    }
    return route.fulfill({ json: { used, csrfToken: 'mock' } })
  })
  await page.goto('/')
  await expect(page.getByText('L4 켜기')).toHaveCount(0)
  const input = page.getByRole('textbox')
  await expect(input).toBeVisible()
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({ path: info.outputPath('home.png'), fullPage: true })
  await page.getByRole('button', { name: '코딩' }).click()
  await expect(input).toHaveValue(/Java/)
  await input.fill('예시')
  await input.press('Shift+Enter')
  await expect(input).toHaveValue('예시\n')
  await input.fill(question)
  await input.press('Enter')
  await expect(page.getByRole('article')).toHaveText('봄과 여름입니다. 이미지')
  await expect(page.locator('article img')).toHaveCount(0)
  await expect(input).toHaveCount(0)
  expect(messages).toEqual([question])
  await expect(page.getByRole('button', { name: '답변 복사' })).toBeVisible()
  await page.screenshot({ path: info.outputPath('answer.png'), fullPage: true })
  await page.reload()
  await expect(page.getByText('이 대화는 끝났습니다')).toBeVisible()
  await expect(input).toHaveCount(0)
  await page.getByRole('button', { name: '새 대화 시작' }).click()
  await expect(input).toHaveValue('')
  await page.getByRole('button', { name: '다크 모드' }).click()
  await expect(page.getByRole('button', { name: '라이트 모드' })).toBeVisible()
  await page.screenshot({ path: info.outputPath('dark.png'), fullPage: true })
})

test('연결 실패를 알리고 같은 세션에서 추가 질문을 막는다', async ({
  page,
}) => {
  await page.route('**/api/session', route =>
    route.fulfill({ json: { used: false, csrfToken: 'mock' } }),
  )
  await page.route('**/api/chat', route =>
    route.fulfill({
      contentType: 'text/event-stream',
      body: 'event: error\ndata: {"message":"모델 연결 실패"}\n\n',
    }),
  )
  await page.goto('/')
  await page.getByRole('textbox').fill('hello')
  await page.getByRole('button', { name: '질문 보내기' }).click()
  await expect(page.getByRole('alert')).toHaveText('모델 연결 실패')
  await expect(page.getByRole('textbox')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '새 대화 시작' })).toBeVisible()
})

test('다른 탭에서 세션 사용 시 충돌을 표시한다', async ({ page }) => {
  await page.route('**/api/session', route =>
    route.fulfill({ json: { used: false, csrfToken: 'mock' } }),
  )
  await page.route('**/api/chat', route => route.fulfill({ status: 409 }))
  await page.goto('/')
  await page.getByRole('textbox').fill('두 번째 탭')
  await page.getByRole('textbox').press('Enter')
  await expect(page.getByRole('alert')).toContainText('이미 질문')
  await expect(page.getByRole('textbox')).toHaveCount(0)
})

test('세션 초기화 실패 시 질문을 받지 않는다', async ({ page }) => {
  await page.route('**/api/session', route => route.fulfill({ status: 503 }))
  await page.goto('/')
  await expect(page.getByRole('alert')).toContainText(
    '세션에 연결하지 못했습니다',
  )
  await expect(page.getByRole('textbox')).toHaveCount(0)
})
