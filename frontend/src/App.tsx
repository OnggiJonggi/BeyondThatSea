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
  Moon,
  Paperclip,
  Plus,
  ShieldCheck,
  Sun,
  X,
} from 'lucide-react'
import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'

import {
  ask,
  openSession,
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

function Header({ children }: { children?: ReactNode }) {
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
      <button
        className="help"
        onClick={() => help.current?.showModal()}
        aria-label="사용 안내"
      >
        <CircleHelp size={18} />
        <span>사용 안내</span>
      </button>
      <span className="divider" />
      <button
        onClick={() => setDark(!dark)}
        aria-label={dark ? '라이트 모드' : '다크 모드'}
      >
        {dark ? <Sun size={20} /> : <Moon size={20} />}
      </button>
      <dialog ref={help} aria-labelledby="help-title">
        <div className="dialog-title">
          <h2 id="help-title">사용 안내</h2>
          <button aria-label="닫기" onClick={() => help.current?.close()}>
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
    if (
      files.some(
        file => !extensions.some(ext => file.name.toLowerCase().endsWith(ext)),
      )
    ) {
      setFileError('TXT, CSV 등 지원되는 텍스트 파일을 선택해 주세요.')
      return
    }
    setFileError('')
    setReading(true)
    try {
      const selected = await Promise.all(files.map(readAttachment))
      setAttachments(current => [...current, ...selected])
    } catch {
      setFileError(
        '파일을 읽지 못했습니다. UTF-8 형식으로 저장한 뒤 다시 첨부해 주세요.',
      )
    } finally {
      setReading(false)
    }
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
    // 한글 조합을 확정하는 Enter가 전송으로 이어지지 않도록 IME 키 코드도 확인한다.
    if (
      event.key !== 'Enter' ||
      event.shiftKey ||
      event.nativeEvent.isComposing ||
      event.keyCode === 229
    ) {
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
                aria-label={name + ' 삭제'}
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
          <button className="send" aria-label="질문 보내기" disabled={!canSend}>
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

  async function handleCopy() {
    try {
      await navigator.clipboard.writeText(text)
      setLabel('복사 완료')
    } catch {
      setLabel('복사 실패')
    }
    setTimeout(() => setLabel('답변 복사'), 2_000)
  }

  return (
    <button className="copy" onClick={handleCopy}>
      {label === '복사 완료' ? <Check size={16} /> : <Copy size={16} />}
      {label}
    </button>
  )
}

const ChatMessage = memo(function ChatMessage({
  message,
  waiting = false,
}: {
  message: Message
  waiting?: boolean
}) {
  const { role, content, attachments } = message
  if (role === 'user') {
    return (
      <div className="question">
        {attachments.map((name, index) => (
          <div className="file" key={index}>
            <Paperclip size={15} />
            {name}
          </div>
        ))}
        {content}
      </div>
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

function App({
  toolbar,
  available = true,
}: {
  toolbar?: ReactNode
  available?: boolean
}) {
  const [session, setSession] = useState<Session>()
  const [question, setQuestion] = useState<Message>()
  const [composerKey, setComposerKey] = useState(0)
  const [answer, setAnswer] = useState('')
  const [error, setError] = useState<string | null>(null)
  const waiting = !!question
  const welcome = !waiting && !session?.messages.length
  const [loading, setLoading] = useState(false)
  const follow = useRef(true)

  const connect = useCallback(async (previous?: Session) => {
    setLoading(true)
    setError(null)
    try {
      const next = await openSession(previous)
      setSession(next)
      if (previous) {
        setComposerKey(key => key + 1)
      }
    } catch {
      setError('세션에 연결하지 못했습니다. 페이지를 새로고침해 주세요.')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (available) {
      void connect()
    } else {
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

  async function send(request: Question) {
    if (!available || !session || waiting) {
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
      const failure = await ask(request, session.csrfToken, text => {
        content += text
        setAnswer(content)
      })
      if (failure) {
        setError(failure)
        return false
      }
      const reply: Message = { role: 'assistant', content, attachments: [] }
      setSession(current =>
        current === session
          ? { ...session, messages: [...session.messages, userMessage, reply] }
          : current,
      )
      return true
    } catch {
      setError('서버 연결이 끊어졌습니다. 네트워크 상태를 확인해 주세요.')
      return false
    } finally {
      setQuestion(undefined)
    }
  }

  return (
    <>
      <Header>{toolbar}</Header>
      <main className={welcome ? 'welcome' : 'thread'}>
        {!toolbar && !session && !error && <p role="status">연결 중…</p>}
        {session?.messages.map((message, index) => (
          <ChatMessage key={index} message={message} />
        ))}
        {question && (
          <>
            <ChatMessage message={question} />
            <ChatMessage
              waiting
              message={{ role: 'assistant', content: answer, attachments: [] }}
            />
          </>
        )}
        {error && <p role="alert">{error}</p>}
        {(session || toolbar) && (
          <Composer
            key={composerKey}
            welcome={welcome}
            waiting={waiting}
            onSend={send}
            disabled={!available || !session || loading}
          />
        )}
        {session && !welcome && !waiting && (
          <button
            className="restart"
            disabled={loading}
            onClick={() => connect(session)}
          >
            <Plus size={17} />새 대화 시작
          </button>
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
