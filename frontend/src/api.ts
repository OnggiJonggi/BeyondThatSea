import { EventSourceParserStream } from 'eventsource-parser/stream'

export interface AttachmentItem {
  id: string
  name: string
}

export interface Message {
  role: 'user' | 'assistant'
  content: string
  attachments: string[]
  turnId?: string
  attachmentItems?: AttachmentItem[]
}

export interface Question {
  message: string
  attachments: { name: string; content: string }[]
}

export interface RevisionRequest {
  targetTurnId: string
  message: string
  attachments: { name: string; content: string }[]
  removedAttachmentIds: string[]
}

export interface DoneMetadata {
  chatVersion?: string
  turnId?: string
  attachmentItems?: AttachmentItem[]
}

export interface StreamResult {
  error: string | null
  done?: DoneMetadata
  conflict?: boolean
}

export interface Session {
  chatVersion?: string
  messages: Message[]
  csrfToken: string
  authRequired?: boolean
  authenticated?: boolean
  memberName?: string | null
}

export class ApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

async function parseSession(response: Response): Promise<Session> {
  const session: Session = await response.json()
  if (!session.csrfToken || !Array.isArray(session.messages)) {
    throw new Error('세션 오류')
  }
  return session
}

async function readErrorMessage(response: Response): Promise<string | null> {
  try {
    const body: unknown = await response.json()
    if (
      body &&
      typeof body === 'object' &&
      'message' in body &&
      typeof body.message === 'string' &&
      body.message.trim()
    ) {
      return body.message
    }
  } catch {
    // 본문이 비어 있거나 JSON이 아니면 기본 안내 문구를 사용한다.
  }
  return null
}

export async function openSession(previous?: Session): Promise<Session> {
  const response = previous
    ? await fetch('/api/session/new', {
        method: 'POST',
        headers: { 'X-CSRF-TOKEN': previous.csrfToken },
      })
    : await fetch('/api/session', { cache: 'no-store' })
  if (!response.ok) {
    if (response.status === 401) {
      throw new ApiError(401, '로그인이 만료되었습니다. 다시 로그인해 주세요.')
    }
    if (response.status === 409) {
      throw new ApiError(
        409,
        '이 대화에서 다른 답변을 생성 중입니다. 잠시 후 다시 시도해 주세요.',
      )
    }
    if (response.status === 403) {
      throw new ApiError(
        403,
        '세션이 만료되었습니다. 페이지를 새로고침해 주세요.',
      )
    }
    throw new ApiError(response.status, '세션을 열지 못했습니다.')
  }
  return parseSession(response)
}

export async function login(
  loginId: string,
  password: string,
  csrfToken: string,
): Promise<Session> {
  const response = await fetch('/api/auth/login', {
    method: 'POST',
    headers: {
      'X-CSRF-TOKEN': csrfToken,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ loginId, password }),
  })
  if (!response.ok) {
    if (response.status === 403) {
      throw new ApiError(
        403,
        '세션이 만료되었습니다. 페이지를 새로고침해 주세요.',
      )
    }
    const detail = await readErrorMessage(response)
    if (response.status === 401 || response.status === 400) {
      throw new ApiError(
        response.status,
        detail ?? '아이디 또는 비밀번호를 확인해 주세요.',
      )
    }
    throw new ApiError(
      response.status,
      detail ?? '로그인하지 못했습니다. 잠시 후 다시 시도해 주세요.',
    )
  }
  return parseSession(response)
}

export async function logout(csrfToken: string): Promise<Session> {
  const response = await fetch('/api/auth/logout', {
    method: 'POST',
    headers: { 'X-CSRF-TOKEN': csrfToken },
  })
  if (!response.ok) {
    if (response.status === 401) {
      throw new ApiError(401, '로그인이 만료되었습니다. 다시 로그인해 주세요.')
    }
    if (response.status === 403) {
      throw new ApiError(
        403,
        '세션이 만료되었습니다. 페이지를 새로고침해 주세요.',
      )
    }
    const detail = await readErrorMessage(response)
    throw new ApiError(
      response.status,
      detail ?? '로그아웃하지 못했습니다. 잠시 후 다시 시도해 주세요.',
    )
  }
  return parseSession(response)
}

function parseDoneMetadata(data: string): DoneMetadata | undefined {
  if (!data.trim()) {
    return undefined
  }
  try {
    const parsed: unknown = JSON.parse(data)
    if (!parsed || typeof parsed !== 'object') {
      return undefined
    }
    const done: DoneMetadata = {}
    if ('chatVersion' in parsed && typeof parsed.chatVersion === 'string') {
      done.chatVersion = parsed.chatVersion
    }
    if (
      'turnId' in parsed &&
      typeof parsed.turnId === 'string' &&
      parsed.turnId
    ) {
      done.turnId = parsed.turnId
    }
    if ('attachmentItems' in parsed && Array.isArray(parsed.attachmentItems)) {
      done.attachmentItems = parsed.attachmentItems.filter(
        (item): item is AttachmentItem =>
          !!item &&
          typeof item === 'object' &&
          'id' in item &&
          typeof item.id === 'string' &&
          'name' in item &&
          typeof item.name === 'string',
      )
    }
    return done.chatVersion ||
      done.turnId !== undefined ||
      done.attachmentItems !== undefined
      ? done
      : undefined
  } catch {
    return undefined
  }
}

async function readChatStream(
  response: Response,
  append: (text: string) => void,
): Promise<StreamResult> {
  if (!response.body) {
    return { error: '질문을 전송하지 못했습니다.' }
  }
  const events = response.body
    .pipeThrough(new TextDecoderStream())
    .pipeThrough(new EventSourceParserStream())

  let hasContent = false
  for await (const { event, data } of events) {
    if (event === 'done') {
      if (!hasContent) {
        return { error: '모델이 빈 답변을 보냈습니다.' }
      }
      return { error: null, done: parseDoneMetadata(data) }
    }
    if (event === 'error') {
      try {
        const parsed: unknown = JSON.parse(data)
        if (
          parsed &&
          typeof parsed === 'object' &&
          'message' in parsed &&
          typeof parsed.message === 'string' &&
          parsed.message
        ) {
          return { error: parsed.message }
        }
      } catch {
        // 오류 본문이 JSON이 아니면 기본 안내를 사용한다.
      }
      return { error: '답변을 생성하지 못했습니다.' }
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
  return { error: '답변을 받는 도중 연결이 끊어졌습니다.' }
}

export async function ask(
  question: Question,
  session: Session,
  append: (text: string) => void,
): Promise<StreamResult> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: {
      'X-CSRF-TOKEN': session.csrfToken,
      ...(session.chatVersion ? { 'X-Chat-Version': session.chatVersion } : {}),
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
    },
    body: JSON.stringify(question),
  })

  if (response.status === 401 || response.status === 403) {
    throw new ApiError(response.status, '세션을 다시 확인해 주세요.')
  }
  if (response.status === 409) {
    return {
      error:
        '다른 탭에서 대화가 변경되었거나 답변을 생성 중입니다. 최신 대화를 확인해 주세요.',
      conflict: true,
    }
  }
  if (!response.ok || !response.body) {
    return { error: '질문을 전송하지 못했습니다.' }
  }

  return readChatStream(response, append)
}

export async function revise(
  revision: RevisionRequest,
  csrfToken: string,
  append: (text: string) => void,
): Promise<StreamResult> {
  const response = await fetch('/api/chat/revise', {
    method: 'POST',
    headers: {
      'X-CSRF-TOKEN': csrfToken,
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
    },
    body: JSON.stringify(revision),
  })

  if (response.status === 401 || response.status === 403) {
    throw new ApiError(response.status, '세션을 다시 확인해 주세요.')
  }
  if (response.status === 409) {
    return {
      error:
        '마지막 질문만 수정할 수 있거나 다른 답변이 생성 중입니다. 최신 대화를 확인해 주세요.',
      conflict: true,
    }
  }
  if (response.status === 400) {
    const detail = await readErrorMessage(response)
    return {
      error: detail ?? '질문을 입력하거나 첨부 파일을 하나 이상 남겨 주세요.',
    }
  }
  if (response.status === 404) {
    const detail = await readErrorMessage(response)
    return { error: detail ?? '수정할 대화를 찾을 수 없습니다.' }
  }
  if (!response.ok || !response.body) {
    const detail = await readErrorMessage(response)
    return { error: detail ?? '질문을 수정하지 못했습니다.' }
  }

  return readChatStream(response, append)
}
