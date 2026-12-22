import { EventSourceParserStream } from 'eventsource-parser/stream'

export interface Message {
  role: 'user' | 'assistant'
  content: string
  attachments: string[]
}

export interface Question {
  message: string
  attachments: { name: string; content: string }[]
}

export interface Session {
  messages: Message[]
  csrfToken: string
}

export async function openSession(previous?: Session): Promise<Session> {
  const response = previous
    ? await fetch('/api/session/new', {
        method: 'POST',
        headers: { 'X-CSRF-TOKEN': previous.csrfToken },
      })
    : await fetch('/api/session', { cache: 'no-store' })
  if (!response.ok) {
    throw new Error('세션을 열지 못했습니다.')
  }
  const session: Session = await response.json()
  if (!session.csrfToken || !Array.isArray(session.messages)) {
    throw new Error('세션 오류')
  }
  return session
}

export async function ask(
  question: Question,
  csrfToken: string,
  append: (text: string) => void,
) {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: {
      'X-CSRF-TOKEN': csrfToken,
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
    },
    body: JSON.stringify(question),
  })

  if (response.status === 409) {
    return '이 대화에서 다른 답변을 생성 중입니다. 잠시 후 다시 시도해 주세요.'
  }
  if (response.status === 403) {
    return '세션이 만료되었습니다. 페이지를 새로고침해 주세요.'
  }
  if (!response.ok || !response.body) {
    return '질문을 전송하지 못했습니다.'
  }

  const events = response.body
    .pipeThrough(new TextDecoderStream())
    .pipeThrough(new EventSourceParserStream())

  let hasContent = false
  for await (const { event, data } of events) {
    if (event === 'done') {
      return hasContent ? null : '모델이 빈 답변을 보냈습니다.'
    }
    if (event === 'error') {
      return JSON.parse(data).message || '답변을 생성하지 못했습니다.'
    }
    if (event === 'token') {
      const { text } = JSON.parse(data)
      if (typeof text !== 'string') {
        throw new Error('응답 형식 오류')
      }
      hasContent ||= !!text
      append(text)
    }
  }
  return '답변을 받는 도중 연결이 끊어졌습니다.'
}
