import { useEffect, useRef, useState } from 'react'
import { LoaderCircle, Power } from 'lucide-react'
import App from './App'
import './dev.css'

const labels = {
  off: '꺼짐', starting: '준비 중', on: '사용 중', stopping: '종료 중',
  failed: '시작 실패', unverified: '종료 미확인', unknown: '연결 확인 중',
}
type State = keyof typeof labels

export default function DevApp() {
  const [state, setState] = useState<State>('unknown')
  const [busy, setBusy] = useState(false)
  const confirm = useRef<HTMLDialogElement>(null)
  const revision = useRef(0)
  const canStart = state === 'off' || state === 'failed'
  const starting = state === 'starting'

  async function request(action = '') {
    const current = ++revision.current
    if (action) setBusy(true)
    try {
      const response = await fetch('/__dev/gpu' + action, {
        method: action ? 'POST' : 'GET', headers: { 'X-Beyond-Dev': '1' },
        signal: AbortSignal.timeout(5000),
      })
      if (!response.ok && response.status !== 409) throw new Error()
      const result = await response.json()
      if (current === revision.current) setState(Object.hasOwn(labels, result.state) ? result.state : 'unknown')
    } catch {
      if (current === revision.current) setState('unknown')
    } finally {
      if (action) setBusy(false)
    }
  }

  useEffect(() => {
    if (busy) return
    let timer: number
    let active = true
    async function poll() {
      await request()
      if (active) timer = window.setTimeout(poll, 2000)
    }
    void poll()
    return () => { active = false; clearTimeout(timer) }
  }, [busy])

  return <App available={state === 'on'} toolbar={
    <div className="gpu" data-state={state}>
      <span className="gpu-state" role="status">DEV · L4 {labels[state]}</span>
      {(canStart || state === 'on' || starting) &&
        <button disabled={busy} onClick={() => canStart ? confirm.current?.showModal() : void request('/stop')}>
          {starting ? <LoaderCircle size={15} /> : <Power size={15} />}
          {canStart ? 'L4 켜기' : starting ? '시작 취소' : 'L4 끄기'}
        </button>}
      {state === 'unverified' && <a href="https://modal.com/apps" target="_blank" rel="noreferrer">Modal 확인</a>}
      <dialog ref={confirm} aria-labelledby="gpu-title">
        <h2 id="gpu-title">L4를 켤까요?</h2>
        <p>Modal에서 L4 한 장을 실행합니다. 사용 요금이 발생하며 모델 준비에 몇 분이 걸릴 수 있습니다.</p>
        <p>마지막 질문 또는 준비 완료 후 10분이 지나면 자동으로 꺼집니다. 끄면 진행 중인 답변도 중단됩니다.</p>
        <div>
          <button onClick={() => confirm.current?.close()}>취소</button>
          <button className="primary" onClick={() => {
            confirm.current?.close()
            void request('/start')
          }}>실행하기</button>
        </div>
      </dialog>
    </div>
  } />
}
