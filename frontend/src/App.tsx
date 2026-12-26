import {
  memo,
  useCallback,
  useEffect,
  useRef,
  useState,
  type ChangeEvent,
  type KeyboardEvent,
  type ReactNode,
  type SubmitEvent,
} from 'react'
import {
  ArrowUp,
  Box,
  Check,
  CircleHelp,
  CodeXml,
  Copy,
  Feather,
  Languages,
  Lightbulb,
  LogOut,
  Moon,
  Paperclip,
  Pencil,
  Plus,
  ShieldCheck,
  Sun,
  User,
  X,
} from 'lucide-react'
import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'

import {
  ApiError,
  ask,
  login,
  logout,
  openSession,
  revise,
  type AttachmentItem,
  type Message,
  type Question,
  type Session,
} from './api'
import { Sailboat, Waves } from './Sea'

const examples = [
  {
    icon: Feather,
    title: '글쓰기',
    color: '#5677fb',
    prompt: '새로운 프로젝트를 소개하는 짧은 글을 작성해 줘.',
  },
  {
    icon: CodeXml,
    title: '코딩',
    color: '#00a584',
    prompt: 'Java에서 스트림을 사용하는 방법을 예시와 함께 설명해 줘.',
  },
  {
    icon: Lightbulb,
    title: '아이디어',
    color: '#e79b14',
    prompt: '주말에 가볍게 시작할 수 있는 취미를 5가지 추천해 줘.',
  },
  {
    icon: Languages,
    title: '번역',
    color: '#9a64e8',
    prompt:
      '다음 문장을 자연스러운 영어로 번역해 줘.\n\n바다 너머에는 무엇이 있을까?',
  },
]

function Header({
  children,
  account,
}: {
  children?: ReactNode
  account?: ReactNode
}) {
  const help = useRef<HTMLDialogElement>(null)
  const [dark, setDark] = useState(
    () => localStorage.getItem('theme') === 'dark',
  )

  useEffect(() => {
    document.documentElement.dataset.theme = dark ? 'dark' : 'light'
    localStorage.setItem('theme', dark ? 'dark' : 'light')
  }, [dark])

  return (
    <header>
      <div className="brand">
        <img src="/wave.svg" alt="" />
        BeyondThatSea
      </div>
      {children}
      {account}
      {account && <span className="divider account-divider" />}
      <button
        type="button"
        className="help"
        onClick={() => help.current?.showModal()}
        aria-label="사용 안내"
      >
        <CircleHelp size={18} />
        <span>사용 안내</span>
      </button>
      <span className="divider" />
      <button
        type="button"
        onClick={() => setDark(current => !current)}
        aria-label={dark ? '라이트 모드' : '다크 모드'}
      >
        {dark ? <Sun size={20} /> : <Moon size={20} />}
      </button>
      <dialog ref={help} aria-labelledby="help-title">
        <div className="dialog-title">
          <h2 id="help-title">사용 안내</h2>
          <button
            type="button"
            aria-label="닫기"
            onClick={() => help.current?.close()}
          >
            <X size={20} />
          </button>
        </div>
        <p>
          Enter로 전송하고 Shift + Enter로 줄을 바꿉니다. TXT, CSV 등 UTF-8
          텍스트 파일을 첨부할 수 있습니다.
        </p>
        <p>
          대화 내역과 첨부 내용은 Modal에서 실행되는 gpt-oss-20b 모델로 그대로
          전송됩니다. 개인정보나 대외비는 입력하지 마세요.
        </p>
        <p>
          모델을 처음 시작할 때는 응답까지 시간이 걸릴 수 있습니다. 완료된
          대화는 새로고침해도 유지됩니다. 새 대화를 시작하거나 세션이 만료되면
          삭제됩니다.
        </p>
      </dialog>
    </header>
  )
}

const extensions =
  '.txt,.csv,.tsv,.md,.log,.json,.xml,.yaml,.yml,.html,.css,.js,.ts,.py,.java,.sql'.split(
    ',',
  )

async function readAttachment(file: File) {
  const content = new TextDecoder('utf-8', { fatal: true }).decode(
    await file.arrayBuffer(),
  )
  return { name: file.name, content }
}

async function readTextAttachments(
  files: File[],
): Promise<
  | { attachments: Question['attachments']; error: null }
  | { attachments?: undefined; error: string }
> {
  if (
    files.some(
      file => !extensions.some(ext => file.name.toLowerCase().endsWith(ext)),
    )
  ) {
    return { error: 'TXT, CSV 등 지원되는 텍스트 파일을 선택해 주세요.' }
  }
  try {
    const attachments = await Promise.all(files.map(readAttachment))
    return { attachments, error: null }
  } catch {
    return {
      error:
        '파일을 읽지 못했습니다. UTF-8 형식으로 저장한 뒤 다시 첨부해 주세요.',
    }
  }
}

function shouldSubmitOnEnter(event: KeyboardEvent<HTMLTextAreaElement>) {
  // 한글 조합을 확정하는 Enter가 전송으로 이어지지 않도록 IME 키 코드도 확인한다.
  return !(
    event.key !== 'Enter' ||
    event.shiftKey ||
    event.nativeEvent.isComposing ||
    event.keyCode === 229
  )
}

interface RevisionDraft {
  message: string
  attachments: Question['attachments']
  removedAttachmentIds: string[]
  remainingExisting: AttachmentItem[]
}

function RevisionForm({
  original,
  disabled,
  onCancel,
  onSave,
}: {
  original: Message
  disabled: boolean
  onCancel: () => void
  onSave: (draft: RevisionDraft) => Promise<void>
}) {
  const input = useRef<HTMLTextAreaElement>(null)
  const picker = useRef<HTMLInputElement>(null)
  const existingAttachments: AttachmentItem[] =
    original.attachmentItems ??
    original.attachments.map((name, index) => ({ id: String(index), name }))
  const [message, setMessage] = useState(original.content)
  const [removedIds, setRemovedIds] = useState<string[]>([])
  const [addedAttachments, setAddedAttachments] = useState<
    Question['attachments']
  >([])
  const [reading, setReading] = useState(false)
  const [fileError, setFileError] = useState('')

  const remainingExisting = existingAttachments.filter(
    item => !removedIds.includes(item.id),
  )
  const hasContent =
    !!message.trim() ||
    remainingExisting.length > 0 ||
    addedAttachments.length > 0
  const canSave = !disabled && !reading && hasContent

  useEffect(() => {
    const textarea = input.current
    if (!textarea) {
      return
    }
    textarea.style.height = 'auto'
    textarea.style.height = `${textarea.scrollHeight}px`
  }, [message])

  async function handleFiles(event: ChangeEvent<HTMLInputElement>) {
    const files = Array.from(event.target.files ?? [])
    event.target.value = ''
    if (files.length === 0) {
      return
    }
    setFileError('')
    setReading(true)
    const result = await readTextAttachments(files)
    setReading(false)
    if (result.error !== null) {
      setFileError(result.error)
      return
    }
    setAddedAttachments(current => [...current, ...result.attachments])
  }

  function handleRemoveExisting(id: string) {
    setRemovedIds(current =>
      current.includes(id) ? current : [...current, id],
    )
  }

  function handleRemoveAdded(index: number) {
    setAddedAttachments(current => current.filter((_, i) => i !== index))
  }

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSave) {
      return
    }
    await onSave({
      message,
      attachments: addedAttachments,
      removedAttachmentIds: removedIds,
      remainingExisting,
    })
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (!shouldSubmitOnEnter(event)) {
      return
    }
    event.preventDefault()
    event.currentTarget.form?.requestSubmit()
  }

  return (
    <form className="revision-form" onSubmit={handleSubmit}>
      <div className="revision-header">마지막 질문 수정</div>
      <input
        type="file"
        multiple
        hidden
        ref={picker}
        accept={extensions.join(',')}
        onChange={handleFiles}
      />
      {(remainingExisting.length > 0 || addedAttachments.length > 0) && (
        <div className="attachments">
          {remainingExisting.map(item => (
            <button
              key={item.id}
              type="button"
              title={item.name}
              aria-label={`${item.name} 제거`}
              disabled={disabled}
              onClick={() => handleRemoveExisting(item.id)}
            >
              <Paperclip size={14} />
              <span>{item.name}</span>
              <X size={14} />
            </button>
          ))}
          {addedAttachments.map(({ name }, index) => (
            <button
              key={`added-${index}`}
              type="button"
              className="added-attachment"
              title={name}
              aria-label={`${name} 삭제`}
              disabled={disabled}
              onClick={() => handleRemoveAdded(index)}
            >
              <Paperclip size={14} />
              <span>{name}</span>
              <X size={14} />
            </button>
          ))}
        </div>
      )}
      <textarea
        ref={input}
        aria-label="마지막 질문 수정"
        placeholder="수정할 질문을 입력하세요"
        rows={2}
        value={message}
        disabled={disabled}
        onChange={event => setMessage(event.target.value)}
        onKeyDown={handleKeyDown}
      />
      {!hasContent && (
        <p className="revision-notice">
          질문을 입력하거나 첨부 파일을 하나 이상 남겨 주세요.
        </p>
      )}
      {fileError && <p role="alert">{fileError}</p>}
      <div className="controls">
        <button
          type="button"
          aria-label="파일 첨부"
          disabled={reading || disabled}
          onClick={() => picker.current?.click()}
        >
          <Paperclip size={16} />
          {reading ? '읽는 중' : '파일 첨부'}
        </button>
        <div className="revision-actions">
          <button
            type="button"
            className="revision-cancel"
            disabled={disabled}
            onClick={onCancel}
          >
            취소
          </button>
          <button
            type="submit"
            className="primary revision-submit"
            disabled={!canSave}
          >
            저장 후 다시 생성
          </button>
        </div>
      </div>
    </form>
  )
}

function Composer({
  welcome,
  waiting,
  onSend,
  disabled,
}: {
  welcome: boolean
  waiting: boolean
  onSend: (question: Question) => Promise<boolean>
  disabled: boolean
}) {
  const input = useRef<HTMLTextAreaElement>(null)
  const picker = useRef<HTMLInputElement>(null)
  const [message, setMessage] = useState('')
  const [attachments, setAttachments] = useState<Question['attachments']>([])
  const [reading, setReading] = useState(false)
  const [fileError, setFileError] = useState('')
  const canSend =
    !disabled && !reading && (!!message.trim() || attachments.length > 0)

  async function handleFiles(event: ChangeEvent<HTMLInputElement>) {
    const files = Array.from(event.target.files ?? [])
    event.target.value = ''
    if (files.length === 0) {
      return
    }
    setFileError('')
    setReading(true)
    const result = await readTextAttachments(files)
    setReading(false)
    if (result.error !== null) {
      setFileError(result.error)
      return
    }
    setAttachments(current => [...current, ...result.attachments])
  }

  useEffect(() => {
    const textarea = input.current
    if (!textarea) {
      return
    }
    textarea.style.height = 'auto'
    textarea.style.height = `${textarea.scrollHeight}px`
  }, [message, waiting])

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (canSend && (await onSend({ message, attachments }))) {
      setMessage('')
      setAttachments([])
      setFileError('')
    }
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (!shouldSubmitOnEnter(event)) {
      return
    }
    event.preventDefault()
    event.currentTarget.form?.requestSubmit()
  }

  if (waiting) {
    return null
  }
  return (
    <>
      {welcome && (
        <>
          <Sailboat />
          <h1>무엇을 도와드릴까요?</h1>
        </>
      )}
      <form onSubmit={handleSubmit}>
        <input
          type="file"
          multiple
          hidden
          ref={picker}
          accept={extensions.join(',')}
          onChange={handleFiles}
        />
        {attachments.length > 0 && (
          <div className="attachments">
            {attachments.map(({ name }, index) => (
              <button
                key={index}
                type="button"
                title={name}
                aria-label={`${name} 삭제`}
                onClick={() =>
                  setAttachments(current =>
                    current.filter((_, i) => i !== index),
                  )
                }
              >
                <Paperclip size={14} />
                <span>{name}</span>
                <X size={14} />
              </button>
            ))}
          </div>
        )}
        <textarea
          ref={input}
          aria-label="질문"
          placeholder="궁금한 내용을 입력하세요"
          rows={2}
          value={message}
          onChange={event => setMessage(event.target.value)}
          onKeyDown={handleKeyDown}
        />
        <div className="controls">
          <Box size={17} />
          <strong>gpt-oss-20b</strong>
          <span className="divider" />
          <button
            type="button"
            aria-label="파일 첨부"
            disabled={reading}
            onClick={() => picker.current?.click()}
          >
            <Paperclip size={16} />
            {reading ? '읽는 중' : '파일 첨부'}
          </button>
          <button
            type="submit"
            className="send"
            aria-label="질문 보내기"
            disabled={!canSend}
          >
            <ArrowUp size={23} strokeWidth={2.4} />
          </button>
        </div>
      </form>
      {fileError && <p role="alert">{fileError}</p>}
      {welcome && (
        <div className="examples">
          {examples.map(({ icon: Icon, title, color, prompt }) => (
            <button
              key={title}
              type="button"
              onClick={() => {
                setMessage(prompt)
                input.current?.focus()
              }}
            >
              <Icon color={color} size={17} />
              {title}
            </button>
          ))}
        </div>
      )}
    </>
  )
}

function CopyAnswer({ text }: { text: string }) {
  const [label, setLabel] = useState('답변 복사')
  const timer = useRef<number | undefined>(undefined)

  useEffect(() => {
    return () => clearTimeout(timer.current)
  }, [])

  async function handleCopy() {
    clearTimeout(timer.current)
    try {
      await navigator.clipboard.writeText(text)
      setLabel('복사 완료')
    } catch {
      setLabel('복사 실패')
    }
    timer.current = window.setTimeout(() => setLabel('답변 복사'), 2_000)
  }

  return (
    <button type="button" className="copy" onClick={handleCopy}>
      {label === '복사 완료' ? <Check size={16} /> : <Copy size={16} />}
      {label}
    </button>
  )
}

const ChatMessage = memo(function ChatMessage({
  message,
  waiting = false,
  onEdit,
}: {
  message: Message
  waiting?: boolean
  onEdit?: () => void
}) {
  const { role, content, attachments, attachmentItems } = message
  if (role === 'user') {
    return (
      <>
        <div className="question">
          {attachmentItems
            ? attachmentItems.map(item => (
                <div className="file" key={item.id}>
                  <Paperclip size={15} />
                  {item.name}
                </div>
              ))
            : attachments.map((name, index) => (
                <div className="file" key={index}>
                  <Paperclip size={15} />
                  {name}
                </div>
              ))}
          {content}
        </div>
        {onEdit && (
          <button type="button" className="edit-question" onClick={onEdit}>
            <Pencil size={15} />
            수정
          </button>
        )}
      </>
    )
  }

  return (
    <>
      <div className="byline">
        <img src="/wave.svg" alt="" />
        gpt-oss-20b
      </div>
      {waiting && !content && (
        <div role="status" className="pending">
          <span>답변을 준비하고 있습니다</span>
          <small>모델을 처음 시작할 때는 몇 분이 걸릴 수 있습니다.</small>
        </div>
      )}
      {content && (
        <article aria-busy={waiting}>
          <Markdown
            remarkPlugins={[remarkGfm]}
            components={{
              img: ({ alt }) => <span>{alt}</span>,
              a: ({ children, href }) => (
                <a href={href} target="_blank" rel="noreferrer">
                  {children}
                </a>
              ),
            }}
          >
            {content}
          </Markdown>
        </article>
      )}
      {!waiting && content && <CopyAnswer text={content} />}
    </>
  )
})

function LoginForm({
  disabled,
  error,
  onSubmit,
}: {
  disabled: boolean
  error: string | null
  onSubmit: (loginId: string, password: string) => Promise<boolean>
}) {
  const [loginId, setLoginId] = useState('')
  const [password, setPassword] = useState('')
  const canSubmit = !disabled && !!loginId.trim() && !!password

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSubmit) {
      return
    }
    if (await onSubmit(loginId.trim(), password)) {
      setPassword('')
    }
  }

  return (
    <>
      <Sailboat />
      <h1>로그인</h1>
      <p className="auth-description">
        사내 계정으로 로그인해 대화를 시작하세요.
      </p>
      <form className="login-form" onSubmit={handleSubmit}>
        <div className="field">
          <label htmlFor="login-id">아이디</label>
          <input
            id="login-id"
            name="loginId"
            type="text"
            autoComplete="username"
            placeholder="아이디를 입력하세요"
            value={loginId}
            onChange={event => setLoginId(event.target.value)}
            disabled={disabled}
          />
        </div>
        <div className="field">
          <label htmlFor="login-password">비밀번호</label>
          <input
            id="login-password"
            name="password"
            type="password"
            autoComplete="current-password"
            placeholder="비밀번호를 입력하세요"
            value={password}
            onChange={event => setPassword(event.target.value)}
            disabled={disabled}
          />
        </div>
        {error && (
          <p role="alert" className="login-error">
            {error}
          </p>
        )}
        <button
          type="submit"
          className="primary login-submit"
          disabled={!canSubmit}
        >
          {disabled ? '로그인 중…' : '로그인'}
        </button>
      </form>
    </>
  )
}

function isSessionError(error: unknown) {
  return (
    error instanceof ApiError && (error.status === 401 || error.status === 403)
  )
}

function App({
  toolbar,
  available = true,
}: {
  toolbar?: ReactNode
  available?: boolean
}) {
  const [session, setSession] = useState<Session>()
  const [question, setQuestion] = useState<Message>()
  const [revising, setRevising] = useState<Message>()
  const [editing, setEditing] = useState(false)
  const [composerKey, setComposerKey] = useState(0)
  const [answer, setAnswer] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const follow = useRef(true)

  const waiting = !!question || !!revising
  const authRequired = Boolean(session?.authRequired)
  const needsLogin = authRequired && !session?.authenticated
  const authenticated = authRequired && Boolean(session?.authenticated)
  const messages = session?.messages ?? []
  const lastUserIndex =
    messages.length >= 2 &&
    messages[messages.length - 2].role === 'user' &&
    messages[messages.length - 1].role === 'assistant' &&
    messages[messages.length - 2].turnId
      ? messages.length - 2
      : -1
  const welcome = !waiting && (needsLogin || !messages.length)

  const handleUnauthorized = useCallback(async () => {
    setEditing(false)
    setSession(undefined)
    setQuestion(undefined)
    setRevising(undefined)
    setAnswer('')
    setComposerKey(key => key + 1)
    setLoading(true)
    try {
      const next = await openSession()
      setSession(next)
      setError(
        next.authRequired && !next.authenticated
          ? '로그인이 만료되었습니다. 다시 로그인해 주세요.'
          : '세션이 변경되었습니다. 현재 대화를 확인해 주세요.',
      )
    } catch {
      setError('세션에 연결하지 못했습니다. 페이지를 새로고침해 주세요.')
    } finally {
      setLoading(false)
    }
  }, [])

  const handleConflict = useCallback(async () => {
    setEditing(false)
    try {
      const latest = await openSession()
      setSession(latest)
    } catch {
      // 충돌 후 최신 세션 동기화에 실패하면 현재 화면과 충돌 안내를 유지한다.
    }
  }, [])

  const connect = useCallback(
    async (previous?: Session) => {
      setEditing(false)
      setLoading(true)
      setError(null)
      try {
        const next = await openSession(previous)
        setSession(next)
        if (previous) {
          setComposerKey(key => key + 1)
        }
      } catch (caught) {
        if (previous && isSessionError(caught)) {
          await handleUnauthorized()
          return
        }
        if (previous && caught instanceof ApiError && caught.status === 409) {
          setError(caught.message)
          return
        }
        setError('세션에 연결하지 못했습니다. 페이지를 새로고침해 주세요.')
      } finally {
        setLoading(false)
      }
    },
    [handleUnauthorized],
  )

  useEffect(() => {
    if (available) {
      void connect()
    } else {
      setEditing(false)
      setSession(undefined)
    }
  }, [available, connect])

  useEffect(() => {
    function track() {
      follow.current =
        document.documentElement.scrollHeight -
          window.innerHeight -
          window.scrollY <
        100
    }
    window.addEventListener('scroll', track)
    return () => window.removeEventListener('scroll', track)
  }, [])

  useEffect(() => {
    if (follow.current) {
      window.scrollTo(0, document.documentElement.scrollHeight)
    }
  }, [answer, waiting, session])

  async function handleLogin(loginId: string, password: string) {
    if (!available || !session || loading) {
      return false
    }
    setLoading(true)
    setError(null)
    try {
      const next = await login(loginId, password, session.csrfToken)
      setSession(next)
      setComposerKey(key => key + 1)
      return true
    } catch (caught) {
      if (caught instanceof ApiError && caught.status === 403) {
        await handleUnauthorized()
      } else if (caught instanceof ApiError) {
        setError(caught.message)
      } else {
        setError('서버에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.')
      }
      return false
    } finally {
      setLoading(false)
    }
  }

  async function handleLogout() {
    if (!available || !session || waiting || loading) {
      return
    }
    setEditing(false)
    setLoading(true)
    setError(null)
    try {
      const next = await logout(session.csrfToken)
      setSession(next)
      setAnswer('')
      setComposerKey(key => key + 1)
    } catch (caught) {
      if (isSessionError(caught)) {
        await handleUnauthorized()
        return
      }
      if (caught instanceof ApiError) {
        setError(caught.message)
      } else {
        setError('로그아웃하지 못했습니다. 네트워크 상태를 확인해 주세요.')
      }
    } finally {
      setLoading(false)
    }
  }

  async function handleSend(request: Question) {
    if (!available || !session || waiting || editing) {
      return false
    }
    const userMessage: Message = {
      role: 'user',
      content: request.message,
      attachments: request.attachments.map(file => file.name),
    }
    setQuestion(userMessage)
    setAnswer('')
    setError(null)
    follow.current = true
    try {
      let content = ''
      const result = await ask(request, session, text => {
        content += text
        setAnswer(content)
      })
      if (result.conflict) {
        await handleConflict()
      }
      if (result.error) {
        setError(result.error)
        return false
      }
      const savedUser: Message = {
        ...userMessage,
        ...(result.done?.turnId ? { turnId: result.done.turnId } : {}),
        ...(result.done?.attachmentItems
          ? {
              attachmentItems: result.done.attachmentItems,
              attachments: result.done.attachmentItems.map(item => item.name),
            }
          : {}),
      }
      const reply: Message = {
        role: 'assistant',
        content,
        attachments: [],
        ...(result.done?.turnId ? { turnId: result.done.turnId } : {}),
      }
      setSession(current =>
        current === session
          ? {
              ...session,
              chatVersion: result.done?.chatVersion ?? session.chatVersion,
              messages: [...session.messages, savedUser, reply],
            }
          : current,
      )
      return true
    } catch (caught) {
      if (isSessionError(caught)) {
        await handleUnauthorized()
      } else {
        setError('서버 연결이 끊어졌습니다. 네트워크 상태를 확인해 주세요.')
      }
      return false
    } finally {
      setQuestion(undefined)
    }
  }

  function handleNewSession() {
    if (!session) {
      return
    }
    void connect(session)
  }

  const handleStartRevision = useCallback(() => {
    setError(null)
    setEditing(true)
  }, [])

  const handleCancelRevision = useCallback(() => {
    setEditing(false)
  }, [])

  async function handleRevise(draft: RevisionDraft) {
    if (!available || !session || waiting || lastUserIndex < 0) {
      return
    }
    const target = session.messages[lastUserIndex]
    if (!target.turnId) {
      return
    }
    const nextAttachmentNames = [
      ...draft.remainingExisting.map(item => item.name),
      ...draft.attachments.map(file => file.name),
    ]
    setRevising({
      role: 'user',
      content: draft.message,
      attachments: nextAttachmentNames,
      turnId: target.turnId,
    })
    setEditing(false)
    setAnswer('')
    setError(null)
    follow.current = true
    try {
      let content = ''
      const result = await revise(
        {
          targetTurnId: target.turnId,
          message: draft.message,
          attachments: draft.attachments,
          removedAttachmentIds: draft.removedAttachmentIds,
        },
        session.csrfToken,
        text => {
          content += text
          setAnswer(content)
        },
      )
      if (result.conflict) {
        await handleConflict()
      }
      if (result.error) {
        setError(result.error)
        return
      }
      const nextAttachmentItems = result.done?.attachmentItems
      const nextTurnId = result.done?.turnId ?? target.turnId
      const updatedUser: Message = {
        role: 'user',
        content: draft.message,
        attachments: nextAttachmentItems
          ? nextAttachmentItems.map(item => item.name)
          : nextAttachmentNames,
        turnId: nextTurnId,
        ...(nextAttachmentItems
          ? { attachmentItems: nextAttachmentItems }
          : draft.attachments.length === 0
            ? { attachmentItems: draft.remainingExisting }
            : {}),
      }
      const updatedReply: Message = {
        role: 'assistant',
        content,
        attachments: [],
        turnId: nextTurnId,
      }
      setSession(current =>
        current === session
          ? {
              ...session,
              chatVersion: result.done?.chatVersion ?? nextTurnId,
              messages: [
                ...session.messages.slice(0, lastUserIndex),
                updatedUser,
                updatedReply,
              ],
            }
          : current,
      )
    } catch (caught) {
      if (isSessionError(caught)) {
        await handleUnauthorized()
      } else {
        setError('서버 연결이 끊어졌습니다. 네트워크 상태를 확인해 주세요.')
      }
    } finally {
      setRevising(undefined)
    }
  }

  const account = authenticated ? (
    <div className="account">
      {session?.memberName && (
        <span className="member-name">
          <User size={16} />
          <span>{session.memberName}</span>
        </span>
      )}
      <button
        type="button"
        className="logout"
        disabled={waiting || loading}
        onClick={handleLogout}
      >
        <LogOut size={15} />
        로그아웃
      </button>
    </div>
  ) : undefined

  const visibleMessages =
    revising && lastUserIndex >= 0 ? messages.slice(0, lastUserIndex) : messages
  const pendingQuestion = question ?? revising

  return (
    <>
      <Header account={account}>{toolbar}</Header>
      <main className={welcome ? 'welcome' : 'thread'}>
        {needsLogin ? (
          <LoginForm
            disabled={!available || loading}
            error={error}
            onSubmit={handleLogin}
          />
        ) : (
          <>
            {!toolbar && !session && !error && <p role="status">연결 중…</p>}
            {visibleMessages.map((message, index) =>
              editing && index === lastUserIndex ? (
                <RevisionForm
                  key={`revise-${message.turnId ?? index}`}
                  original={message}
                  disabled={!available || loading}
                  onCancel={handleCancelRevision}
                  onSave={handleRevise}
                />
              ) : (
                <ChatMessage
                  key={index}
                  message={message}
                  onEdit={
                    !waiting && !loading && !editing && index === lastUserIndex
                      ? handleStartRevision
                      : undefined
                  }
                />
              ),
            )}
            {pendingQuestion && (
              <>
                <ChatMessage message={pendingQuestion} />
                <ChatMessage
                  waiting
                  message={{
                    role: 'assistant',
                    content: answer,
                    attachments: [],
                  }}
                />
              </>
            )}
            {error && <p role="alert">{error}</p>}
            {(session || toolbar) && (
              <Composer
                key={composerKey}
                welcome={welcome}
                waiting={waiting || editing}
                onSend={handleSend}
                disabled={!available || !session || loading}
              />
            )}
            {session && !welcome && !waiting && !editing && (
              <button
                type="button"
                className="restart"
                disabled={loading}
                onClick={handleNewSession}
              >
                <Plus size={17} />새 대화 시작
              </button>
            )}
          </>
        )}
      </main>
      <footer>
        <ShieldCheck size={16} />
        <span>
          대화와 첨부 내용은 외부 AI로 전송됩니다. 개인정보나 대외비는 입력하지
          마세요.
        </span>
      </footer>
      {welcome && <Waves />}
    </>
  )
}

export default App
