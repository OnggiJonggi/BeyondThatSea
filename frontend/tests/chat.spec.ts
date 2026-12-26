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

test('인증이 필요한 환경에서 로그인, 대화, 새 대화, 로그아웃을 수행한다', async ({
  page,
}) => {
  const history: Message[] = []
  let authenticated = false
  let csrfToken = 'csrf-anon'

  await page.route('**/api/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (req.method() === 'POST') {
      expect(req.headers()['x-csrf-token']).toBe(csrfToken)
    }
    if (path === '/api/auth/login') {
      const { loginId, password } = req.postDataJSON()
      if (loginId !== 'hong' || password !== 'secret-pass') {
        return route.fulfill({
          status: 401,
          json: { message: '아이디 또는 비밀번호가 올바르지 않습니다.' },
        })
      }
      authenticated = true
      csrfToken = 'csrf-auth'
      history.length = 0
      return route.fulfill({
        json: {
          messages: history,
          csrfToken,
          authRequired: true,
          authenticated: true,
          memberName: '홍길동',
        },
      })
    }
    if (path === '/api/auth/logout') {
      authenticated = false
      csrfToken = 'csrf-logged-out'
      history.length = 0
      return route.fulfill({
        json: {
          messages: [],
          csrfToken,
          authRequired: true,
          authenticated: false,
        },
      })
    }
    if (path === '/api/chat') {
      history.push(
        { role: 'user', content: req.postDataJSON().message, attachments: [] },
        { role: 'assistant', content: '인증된 응답입니다.', attachments: [] },
      )
      return route.fulfill({
        contentType: 'text/event-stream',
        body: 'event: token\ndata: {"text":"인증된 응답입니다."}\n\nevent: done\ndata: {}\n\n',
      })
    }
    if (path === '/api/session/new') {
      history.length = 0
    }
    return route.fulfill({
      json: {
        messages: authenticated ? history : [],
        csrfToken,
        authRequired: true,
        authenticated,
        memberName: authenticated ? '홍길동' : null,
      },
    })
  })

  await page.goto('/')
  const idInput = page.getByLabel('아이디')
  const passwordInput = page.getByLabel('비밀번호')
  const submitButton = page.getByRole('button', { name: '로그인' })

  await expect(idInput).toHaveAttribute('autocomplete', 'username')
  await expect(passwordInput).toHaveAttribute(
    'autocomplete',
    'current-password',
  )
  await expect(page.getByRole('textbox', { name: '질문' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '로그아웃' })).toHaveCount(0)
  await expect(submitButton).toBeDisabled()

  await idInput.fill('hong')
  await passwordInput.fill('wrong-pass')
  await submitButton.click()
  await expect(page.getByRole('alert')).toHaveText(
    '아이디 또는 비밀번호가 올바르지 않습니다.',
  )
  await expect(page.getByRole('textbox', { name: '질문' })).toHaveCount(0)

  await passwordInput.fill('secret-pass')
  await submitButton.click()

  await expect(page.getByText('홍길동')).toBeVisible()
  await expect(page.getByRole('button', { name: '로그아웃' })).toBeVisible()
  await expect(page.getByRole('alert')).toHaveCount(0)
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  ).toBe(true)

  const chatInput = page.getByRole('textbox', { name: '질문' })
  await expect(chatInput).toBeVisible()
  await chatInput.fill('안녕하세요')
  await chatInput.press('Enter')
  await expect(page.getByRole('article')).toHaveText('인증된 응답입니다.')

  await page.getByRole('button', { name: '새 대화 시작' }).click()
  await expect(page.getByRole('article')).toHaveCount(0)
  await expect(page.getByText('홍길동')).toBeVisible()
  await expect(page.getByRole('button', { name: '로그아웃' })).toBeVisible()

  await page.getByRole('button', { name: '로그아웃' }).click()
  await expect(page.getByLabel('아이디')).toHaveValue('')
  await expect(page.getByLabel('비밀번호')).toHaveValue('')
  await expect(page.getByRole('textbox', { name: '질문' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '로그아웃' })).toHaveCount(0)
  await expect(page.getByRole('alert')).toHaveCount(0)
})

test('질문 전송 중 로그인 만료(401) 시 로그인 화면으로 전환한다', async ({
  page,
}) => {
  let authenticated = true
  await page.route('**/api/session', route =>
    route.fulfill({
      json: {
        messages: [],
        csrfToken: authenticated ? 'csrf-auth' : 'csrf-expired',
        authRequired: true,
        authenticated,
        memberName: authenticated ? '홍길동' : null,
      },
    }),
  )
  await page.route('**/api/chat', route => {
    authenticated = false
    return route.fulfill({ status: 401 })
  })

  await page.goto('/')
  const chatInput = page.getByRole('textbox', { name: '질문' })
  await chatInput.fill('만료 테스트')
  await chatInput.press('Enter')

  await expect(page.getByLabel('아이디')).toBeVisible()
  await expect(page.getByRole('alert')).toContainText('로그인이 만료되었습니다')
})

test('마지막 질문만 수정하고 중복 첨부 제거·실패 보존·성공 갱신을 수행한다', async ({
  page,
}) => {
  let reviseCalls = 0
  const revisePayloads: unknown[] = []
  await page.route('**/api/session', route =>
    route.fulfill({
      json: {
        csrfToken: 'csrf-auth',
        authRequired: true,
        authenticated: true,
        memberName: '홍길동',
        messages: [
          {
            role: 'user',
            content: '첫 번째 질문',
            attachments: [],
            turnId: 'turn-1',
            attachmentItems: [],
          },
          {
            role: 'assistant',
            content: '첫 번째 답변',
            attachments: [],
            turnId: 'turn-1',
          },
          {
            role: 'user',
            content: '두 번째 질문',
            attachments: ['a.txt', 'a.txt'],
            turnId: 'turn-2',
            attachmentItems: [
              { id: 'att-1', name: 'a.txt' },
              { id: 'att-2', name: 'a.txt' },
            ],
          },
          {
            role: 'assistant',
            content: '두 번째 답변',
            attachments: [],
            turnId: 'turn-2',
          },
        ],
      },
    }),
  )
  await page.route('**/api/chat/revise', async route => {
    const req = route.request()
    expect(req.headers()['x-csrf-token']).toBe('csrf-auth')
    revisePayloads.push(req.postDataJSON())
    reviseCalls++
    if (reviseCalls === 1) {
      return route.fulfill({
        contentType: 'text/event-stream',
        body: 'event: error\ndata: {"message":"재생성 실패"}\n\n',
      })
    }
    if (reviseCalls === 2) {
      return route.fulfill({
        contentType: 'text/event-stream',
        body: [
          'event: token\ndata: {"text":"수정된 답변입니다."}',
          'event: done\ndata: {"turnId":"turn-3","attachmentItems":[{"id":"att-2","name":"a.txt"},{"id":"att-3","name":"new.txt"}]}',
          '',
        ].join('\n\n'),
      })
    }
    return route.fulfill({
      contentType: 'text/event-stream',
      body: [
        'event: token\ndata: {"text":"재수정 답변입니다."}',
        'event: done\ndata: {"turnId":"turn-4","attachmentItems":[{"id":"att-2","name":"a.txt"},{"id":"att-3","name":"new.txt"}]}',
        '',
      ].join('\n\n'),
    })
  })

  await page.goto('/')
  const editButton = page.getByRole('button', { name: '수정' })
  await expect(editButton).toHaveCount(1)

  await editButton.click()
  await expect(
    page.getByRole('textbox', { name: '질문', exact: true }),
  ).toHaveCount(0)
  await expect(page.getByRole('button', { name: '새 대화 시작' })).toHaveCount(
    0,
  )

  const editor = page.getByRole('textbox', { name: '마지막 질문 수정' })
  const saveButton = page.getByRole('button', { name: '저장 후 다시 생성' })
  const removeButtons = page.getByRole('button', { name: 'a.txt 제거' })
  await expect(editor).toHaveValue('두 번째 질문')
  await expect(removeButtons).toHaveCount(2)

  await removeButtons.first().click()
  await expect(removeButtons).toHaveCount(1)
  await removeButtons.first().click()
  await expect(removeButtons).toHaveCount(0)

  await editor.fill('   ')
  await expect(saveButton).toBeDisabled()
  await expect(
    page.getByText('질문을 입력하거나 첨부 파일을 하나 이상 남겨 주세요.'),
  ).toBeVisible()

  await page.getByRole('button', { name: '취소' }).click()
  await expect(page.locator('.question').last()).toContainText('두 번째 질문')
  await expect(page.locator('.question').last().locator('.file')).toHaveText([
    'a.txt',
    'a.txt',
  ])
  await expect(page.getByRole('article').last()).toHaveText('두 번째 답변')

  await editButton.click()
  await page.getByRole('button', { name: 'a.txt 제거' }).first().click()
  await editor.fill('실패할 수정 질문')
  await saveButton.click()
  await expect(page.getByRole('alert')).toHaveText('재생성 실패')
  await expect(page.locator('.question').last()).toContainText('두 번째 질문')
  await expect(page.locator('.question').last().locator('.file')).toHaveText([
    'a.txt',
    'a.txt',
  ])
  await expect(page.getByRole('article').last()).toHaveText('두 번째 답변')

  await editButton.click()
  await page.getByRole('button', { name: 'a.txt 제거' }).first().click()
  await page.locator('.revision-form input[type=file]').setInputFiles({
    name: 'new.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('새 첨부 내용'),
  })
  await editor.fill('수정된 두 번째 질문')
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  ).toBe(true)
  await saveButton.click()

  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(page.getByRole('article').first()).toHaveText('첫 번째 답변')
  await expect(page.getByRole('article').last()).toHaveText(
    '수정된 답변입니다.',
  )
  await expect(page.locator('.question').last()).toContainText(
    '수정된 두 번째 질문',
  )
  await expect(page.locator('.question').last().locator('.file')).toHaveText([
    'a.txt',
    'new.txt',
  ])
  expect(revisePayloads[1]).toEqual({
    targetTurnId: 'turn-2',
    message: '수정된 두 번째 질문',
    attachments: [{ name: 'new.txt', content: '새 첨부 내용' }],
    removedAttachmentIds: ['att-1'],
  })

  await expect(editButton).toHaveCount(1)
  await editButton.click()
  await editor.fill('다시 수정한 질문')
  await saveButton.click()
  await expect(page.getByRole('article').last()).toHaveText(
    '재수정 답변입니다.',
  )
  expect(revisePayloads[2]).toEqual({
    targetTurnId: 'turn-3',
    message: '다시 수정한 질문',
    attachments: [],
    removedAttachmentIds: [],
  })
})

test('질문 완료 메타데이터로 즉시 수정하고 충돌(409) 시 최신 대화를 동기화한다', async ({
  page,
}) => {
  let synced = false
  await page.route('**/api/session', route =>
    route.fulfill({
      json: {
        csrfToken: 'csrf-auth',
        authRequired: true,
        authenticated: true,
        memberName: '홍길동',
        messages: synced
          ? [
              {
                role: 'user',
                content: '초기 질문',
                attachments: [],
                turnId: 'turn-1',
                attachmentItems: [],
              },
              {
                role: 'assistant',
                content: '초기 답변',
                attachments: [],
                turnId: 'turn-1',
              },
              {
                role: 'user',
                content: '다른 탭의 새 질문',
                attachments: [],
                turnId: 'turn-2',
                attachmentItems: [],
              },
              {
                role: 'assistant',
                content: '다른 탭의 새 답변',
                attachments: [],
                turnId: 'turn-2',
              },
            ]
          : [],
      },
    }),
  )
  await page.route('**/api/chat', route =>
    route.fulfill({
      contentType: 'text/event-stream',
      body: [
        'event: token\ndata: {"text":"초기 답변"}',
        'event: done\ndata: {"turnId":"turn-1","attachmentItems":[]}',
        '',
      ].join('\n\n'),
    }),
  )
  await page.route('**/api/chat/revise', route => {
    synced = true
    return route.fulfill({ status: 409 })
  })

  await page.goto('/')
  const input = page.getByRole('textbox', { name: '질문' })
  await input.fill('초기 질문')
  await input.press('Enter')

  await expect(page.getByRole('article')).toHaveText('초기 답변')
  const editButton = page.getByRole('button', { name: '수정' })
  await expect(editButton).toHaveCount(1)

  await editButton.click()
  await page
    .getByRole('textbox', { name: '마지막 질문 수정' })
    .fill('충돌 수정')
  await page.getByRole('button', { name: '저장 후 다시 생성' }).click()

  await expect(page.getByRole('alert')).toContainText(
    '마지막 질문만 수정할 수 있거나',
  )
  await expect(page.getByRole('article')).toHaveCount(2)
  await expect(page.getByRole('article').last()).toHaveText('다른 탭의 새 답변')
  await expect(page.locator('.question').last()).toContainText(
    '다른 탭의 새 질문',
  )
  await expect(editButton).toHaveCount(1)
})

test('대화 버전이 바뀌면 최신 대화를 불러오고 초안은 직접 재전송할 때까지 보존한다', async ({
  page,
}) => {
  const versions: string[] = []
  await page.route('**/api/session', route =>
    route.fulfill({
      json: {
        csrfToken: 'mock',
        chatVersion: versions.length ? 'other' : 'initial',
        messages: versions.length
          ? [
              { role: 'user', content: '다른 탭의 질문', attachments: [] },
              { role: 'assistant', content: '다른 탭의 답변', attachments: [] },
            ]
          : [],
      },
    }),
  )
  await page.route('**/api/chat', route => {
    versions.push(route.request().headers()['x-chat-version'])
    if (versions.length === 1) {
      return route.fulfill({ status: 409 })
    }
    return route.fulfill({
      contentType: 'text/event-stream',
      body: 'event: token\ndata: {"text":"답변"}\n\nevent: done\ndata: {"chatVersion":"updated"}\n\n',
    })
  })
  await page.goto('/')
  const input = page.getByRole('textbox')
  await input.fill('초안')
  await input.press('Enter')
  await expect(page.getByText('다른 탭의 답변')).toBeVisible()
  await expect(input).toHaveValue('초안')
  expect(versions).toEqual(['initial'])
  await input.press('Enter')
  await expect(input).toHaveValue('')
  await input.fill('다음 질문')
  await input.press('Enter')
  await expect(input).toHaveValue('')
  expect(versions).toEqual(['initial', 'other', 'updated'])
})

test('수정 취소와 재생성 이후에도 다음 질문의 초안과 파일을 유지한다', async ({
  page,
}) => {
  await page.route('**/api/session', route =>
    route.fulfill({
      json: {
        csrfToken: 'mock',
        chatVersion: 'head',
        messages: [
          { role: 'user', content: '첫 질문', attachments: [], turnId: 'head' },
          {
            role: 'assistant',
            content: '첫 답변',
            attachments: [],
            turnId: 'head',
          },
        ],
      },
    }),
  )
  await page.route('**/api/chat/revise', route =>
    route.fulfill({
      contentType: 'text/event-stream',
      body: 'event: token\ndata: {"text":"수정 답변"}\n\nevent: done\ndata: {"turnId":"new","chatVersion":"new"}\n\n',
    }),
  )
  await page.goto('/')
  const input = page.getByRole('textbox', { name: '질문', exact: true })
  await input.fill('다음 질문 초안')
  await page.locator('input[type=file]').setInputFiles({
    name: 'draft.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('sample'),
  })
  const file = page.getByRole('button', { name: 'draft.txt 삭제' })
  await expect(file).toBeVisible()
  for (const name of ['취소', '저장 후 다시 생성']) {
    await page.getByRole('button', { name: '수정' }).click()
    await page.getByRole('button', { name }).click()
    await expect(input).toHaveValue('다음 질문 초안')
    await expect(file).toBeVisible()
  }
  await expect(page.getByRole('article')).toHaveText('수정 답변')
})

for (const action of ['질문', '수정', '새 대화 시작', '로그아웃']) {
  test(`${action} 중 403 응답을 받으면 이전 대화를 비우고 새 로그인 세션을 조회한다`, async ({
    page,
  }) => {
    let posts = 0
    await page.route('**/api/**', route => {
      if (route.request().method() === 'POST') {
        posts++
        return route.fulfill({ status: 403 })
      }
      return route.fulfill({
        json: {
          authRequired: true,
          authenticated: posts === 0,
          csrfToken: posts ? 'new' : 'old',
          messages: posts
            ? []
            : [
                {
                  role: 'user',
                  content: '첫 질문',
                  attachments: [],
                  turnId: 'head',
                },
                {
                  role: 'assistant',
                  content: '첫 답변',
                  attachments: [],
                  turnId: 'head',
                },
              ],
        },
      })
    })
    await page.goto('/')
    await expect(page.getByRole('article')).toHaveText('첫 답변')
    if (action === '질문') {
      await page.getByRole('textbox').fill('두 번째 질문')
      await page.getByRole('textbox').press('Enter')
    } else {
      await page.getByRole('button', { name: action, exact: true }).click()
      if (action === '수정') {
        await page.getByRole('button', { name: '저장 후 다시 생성' }).click()
      }
    }
    await expect(page.getByLabel('아이디')).toBeVisible()
    await expect(page.getByRole('article')).toHaveCount(0)
    await expect(page.getByRole('alert')).toContainText(
      '로그인이 만료되었습니다',
    )
    expect(posts).toBe(1)
  })
}
