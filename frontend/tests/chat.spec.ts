import { expect, test } from '@playwright/test'
import type { Message } from '../src/api'

test('원문 전송과 답변 표시, 새로고침 후 후속 질문 및 새 대화', async ({
  page,
}, info) => {
  const history: Message[] = []
  const messages: string[] = []
  const question = '  예시 질문\n\n봄 & 여름 <example>  '
  await page.route('**/api/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (req.method() === 'POST') {
      expect(req.headers()['x-csrf-token']).toBe('mock')
    }
    if (path === '/api/chat') {
      history.push(
        { role: 'user', content: req.postDataJSON().message, attachments: [] },
        {
          role: 'assistant',
          content:
            '**봄**과 여름입니다. ![이미지](https://example.invalid/p.png)',
          attachments: [],
        },
      )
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
      history.length = 0
    }
    return route.fulfill({ json: { messages: history, csrfToken: 'mock' } })
  })
  await page.goto('/')
  await expect(page.getByText('L4 켜기')).toHaveCount(0)
  const input = page.getByRole('textbox')
  await expect(input).toBeVisible()
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({ path: info.outputPath('home.png'), fullPage: true })
  await page.getByRole('button', { name: '코딩' }).click()
  await expect(input).toHaveValue(/Java/)
  await input.fill('   ')
  await expect(page.getByRole('button', { name: '질문 보내기' })).toBeDisabled()
  await input.fill('예시')
  await input.press('Shift+Enter')
  await expect(input).toHaveValue('예시\n')
  await input.fill(question)
  await input.press('Enter')
  await expect(page.getByRole('article')).toHaveText('봄과 여름입니다. 이미지')
  await expect(page.locator('article img')).toHaveCount(0)
  await expect(input).toHaveValue('')
  expect(messages).toEqual([question])
  await expect(page.getByRole('button', { name: '답변 복사' })).toBeVisible()
  await page.screenshot({ path: info.outputPath('answer.png'), fullPage: true })
  await page.reload()
  await expect(page.getByRole('article')).toHaveText('봄과 여름입니다. 이미지')
  await input.fill('한 번 더')
  await input.press('Enter')
  await expect(page.getByRole('article')).toHaveCount(2)
  expect(messages).toEqual([question, '한 번 더'])
  await page.getByRole('button', { name: '새 대화 시작' }).click()
  await expect(page.getByRole('article')).toHaveCount(0)
  await expect(input).toHaveValue('')
  await page.getByRole('button', { name: '다크 모드' }).click()
  await expect(page.getByRole('button', { name: '라이트 모드' })).toBeVisible()
  await page.screenshot({ path: info.outputPath('dark.png'), fullPage: true })
})

test('연결 실패 시 첨부와 입력을 유지하고 재전송할 수 있다', async ({
  page,
}) => {
  await page.route('**/api/session', route =>
    route.fulfill({ json: { messages: [], csrfToken: 'mock' } }),
  )
  await page.route('**/api/chat', route =>
    route.fulfill({
      contentType: 'text/event-stream',
      body: 'event: error\ndata: {"message":"모델 연결 실패"}\n\n',
    }),
  )
  await page.goto('/')
  await page.locator('input[type=file]').setInputFiles({
    name: '예시.TXT',
    mimeType: 'text/plain',
    buffer: Buffer.from('첨부 테스트'),
  })
  await page.getByRole('textbox').fill('hello')
  await page.getByRole('button', { name: '질문 보내기' }).click()
  await expect(page.getByRole('alert')).toHaveText('모델 연결 실패')
  await expect(page.getByRole('textbox')).toHaveValue('hello')
  await expect(
    page.getByRole('button', { name: '예시.TXT 삭제' }),
  ).toBeVisible()
  await page.route('**/api/chat', route =>
    route.fulfill({
      contentType: 'text/event-stream',
      body: 'event: token\ndata: {"text":"성공"}\n\nevent: done\ndata: {}\n\n',
    }),
  )
  await page.getByRole('textbox').press('Enter')
  await expect(page.getByRole('article')).toHaveText('성공')
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(page.locator('.question')).toContainText('예시.TXT')
})

test('다른 탭에서 세션 사용 시 충돌을 표시한다', async ({ page }) => {
  await page.route('**/api/session', route =>
    route.fulfill({ json: { messages: [], csrfToken: 'mock' } }),
  )
  await page.route('**/api/chat', route => route.fulfill({ status: 409 }))
  await page.goto('/')
  await page.getByRole('textbox').fill('두 번째 탭')
  await page.getByRole('textbox').press('Enter')
  await expect(page.getByRole('alert')).toContainText('답변을 생성 중')
  await expect(page.getByRole('textbox')).toHaveValue('두 번째 탭')
})

test('세션 초기화 실패 시 질문을 받지 않는다', async ({ page }) => {
  await page.route('**/api/session', route => route.fulfill({ status: 503 }))
  await page.goto('/')
  await expect(page.getByRole('alert')).toContainText(
    '세션에 연결하지 못했습니다',
  )
  await expect(page.getByRole('textbox')).toHaveCount(0)
})

test('텍스트 파일만 여러 개 첨부하고 선택한 파일을 제거한 뒤 전송한다', async ({
  page,
}) => {
  await page.route('**/api/session', route =>
    route.fulfill({ json: { messages: [], csrfToken: 'mock' } }),
  )
  await page.route('**/api/chat', route =>
    route.fulfill({
      contentType: 'text/event-stream',
      body: 'event: token\ndata: {"text":"확인"}\n\nevent: done\ndata: {}\n\n',
    }),
  )
  await page.goto('/')
  const picker = page.locator('input[type=file]')
  const send = page.getByRole('button', { name: '질문 보내기' })
  await picker.setInputFiles({
    name: 'test.pdf',
    mimeType: 'application/pdf',
    buffer: Buffer.from('pdf'),
  })
  await expect(page.getByRole('alert')).toContainText('텍스트 파일')
  await picker.setInputFiles({
    name: 'invalid.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from([255]),
  })
  await expect(page.getByRole('alert')).toContainText('UTF-8')
  await expect(send).toBeDisabled()
  const attachments = [
    { name: '데이터.csv', content: '상품,수량\r\n연필,10' },
    { name: '필기.TXT', content: '간단히 요약' },
  ]
  const files = [...attachments, { name: '삭제.md', content: '제거할 내용' }]
  const chooser = page.waitForEvent('filechooser')
  await page.getByRole('button', { name: '파일 첨부' }).click()
  await (
    await chooser
  ).setFiles(
    files.map(({ name, content }) => ({
      name,
      mimeType: 'text/plain',
      buffer: Buffer.from(content),
    })),
  )
  await page.getByRole('button', { name: '삭제.md 삭제' }).click()
  await expect(page.getByRole('alert')).toHaveCount(0)
  const pending = page.waitForRequest('**/api/chat')
  await send.click()
  expect((await pending).postDataJSON()).toEqual({ message: '', attachments })
  await expect(page.getByRole('article')).toHaveText('확인')
  await expect(page.locator('.question .file')).toHaveText(
    attachments.map(file => file.name),
  )
  await expect(send).toBeDisabled()
  await expect(page.locator('.attachments')).toHaveCount(0)
})
