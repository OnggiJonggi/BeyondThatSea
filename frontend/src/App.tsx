import {
  useCallback,
  useEffect,
  useRef,
  useState,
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
  Plus,
  ShieldCheck,
  Sun,
  X,
} from 'lucide-react'
import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'

import { ask, openSession, type Session } from './api'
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
          대화마다 한 번만 질문할 수 있습니다. Enter로 전송하고 Shift + Enter로
          줄을 바꿉니다.
        </p>
        <p>
          질문은 Modal에서 실행되는 gpt-oss-20b 모델로 그대로 전송됩니다.
          개인정보나 대외비는 입력하지 마세요.
        </p>
        <p>
          모델을 처음 시작할 때는 응답까지 시간이 걸릴 수 있습니다.
          새로고침하거나 새 대화를 시작하면 이전 답변은 사라집니다.
        </p>
      </dialog>
    </header>
  )
}

function Composer({
  onSend,
  disabled,
}: {
  onSend: (text: string) => void
  disabled: boolean
}) {
  const input = useRef<HTMLTextAreaElement>(null)
  const [message, setMessage] = useState('')

  useEffect(() => {
    const textarea = input.current!
    textarea.style.height = 'auto'
    textarea.style.height = `${textarea.scrollHeight}px`
  }, [message])

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!disabled && message.length) {
      onSend(message)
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

  return (
    <>
      <Sailboat />
      <h1>무엇을 도와드릴까요?</h1>
      <form onSubmit={handleSubmit}>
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
          대화당 질문 1회
          <button
            className="send"
            aria-label="질문 보내기"
            disabled={disabled || !message}
          >
            <ArrowUp size={23} strokeWidth={2.4} />
          </button>
        </div>
      </form>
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

function App({
  toolbar,
  available = true,
}: {
  toolbar?: ReactNode
  available?: boolean
}) {
  const [session, setSession] = useState<Session>()
  const [question, setQuestion] = useState('')
  const [answer, setAnswer] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [waiting, setWaiting] = useState(false)
  const [loading, setLoading] = useState(false)
  const follow = useRef(true)

  const connect = useCallback(async (previous?: Session) => {
    setLoading(true)
    setError(null)
    try {
      const next = await openSession(previous)
      setSession(next)
      setQuestion('')
      setAnswer('')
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
  }, [answer, waiting])

  async function send(message: string) {
    if (!available || !session || session.used) {
      return
    }
    setSession({ ...session, used: true })
    setWaiting(true)
    setQuestion(message)
    follow.current = true
    try {
      setError(
        await ask(message, session.csrfToken, text =>
          setAnswer(value => value + text),
        ),
      )
    } catch {
      setError('서버 연결이 끊어졌습니다. 네트워크 상태를 확인해 주세요.')
    } finally {
      setWaiting(false)
    }
  }

  return (
    <>
      <Header>{toolbar}</Header>
      <main className={question ? 'thread' : 'welcome'}>
        {!toolbar && !session && !error && <p role="status">연결 중…</p>}
        {!question && !session?.used && (session || toolbar) && (
          <Composer
            onSend={send}
            disabled={!available || !session || loading}
          />
        )}
        {question ? (
          <>
            <div className="question">{question}</div>
            <div className="byline">
              <img src="/wave.svg" alt="" />
              gpt-oss-20b
            </div>
            {waiting && !answer && (
              <div role="status" className="pending">
                <span>답변을 준비하고 있습니다</span>
                <small>모델을 처음 시작할 때는 몇 분이 걸릴 수 있습니다.</small>
              </div>
            )}
            {answer && (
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
                  {answer}
                </Markdown>
              </article>
            )}
            {!waiting && answer && <CopyAnswer text={answer} />}
          </>
        ) : (
          session?.used && (
            <>
              <Sailboat />
              <h1>이 대화는 끝났습니다</h1>
              <p>새 대화를 시작하면 다시 질문할 수 있습니다.</p>
            </>
          )
        )}
        {error && <p role="alert">{error}</p>}
        {session?.used && !waiting && (
          <button
            className="primary"
            disabled={loading}
            onClick={() => connect(session)}
          >
            <Plus size={18} />새 대화 시작
          </button>
        )}
      </main>
      <footer>
        <ShieldCheck size={16} />
        <span>
          질문은 외부 AI로 전송됩니다. 개인정보나 대외비는 입력하지 마세요.
        </span>
      </footer>
      {!question && <Waves />}
    </>
  )
}

export default App
