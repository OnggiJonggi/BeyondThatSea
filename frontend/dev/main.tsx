import { useCallback, useEffect, useRef, useState } from 'react'
import { LoaderCircle, Power } from 'lucide-react'
import { createRoot } from 'react-dom/client'

import App from '../src/App'

import 'pretendard/dist/web/variable/pretendardvariable-dynamic-subset.css'
import '../src/style.css'
import './dev.css'

const labels = {
  off: '꺼짐',
  starting: '준비 중',
  on: '사용 중',
  stopping: '종료 중',
  failed: '실행 실패',
  unverified: '종료 미확인',
  unknown: '연결 확인 중',
  checking: '상태 조회 중',
  external: '외부 실행 중',
  offline: '조회 실패',
}
const stages = {
  weights: '모델 파일 확인',
  spring: '로컬 서버 시작',
  engine: '추론 서버 준비',
}

interface GpuStatus {
  state: keyof typeof labels
  stage?: keyof typeof stages
  remainingSeconds?: number
}

function statusDetail({ state, stage, remainingSeconds }: GpuStatus) {
  if (
    state === 'on' &&
    remainingSeconds !== undefined &&
    Number.isInteger(remainingSeconds)
  ) {
    const minutes = Math.floor(remainingSeconds / 60)
    const seconds = String(remainingSeconds % 60).padStart(2, '0')
    return `자동 종료까지 ${minutes}:${seconds}`
  }
  if (state === 'starting' && stage && Object.hasOwn(stages, stage)) {
    return stages[stage]
  }
  return state === 'stopping' ? '컨테이너 종료 확인 중' : ''
}

function DevApp() {
  const [status, setStatus] = useState<GpuStatus>({ state: 'unknown' })
  const [busy, setBusy] = useState(false)
  const confirm = useRef<HTMLDialogElement>(null)
  const revision = useRef(0)
  const { state } = status
  const detail = statusDetail(status)
  const canStart = state === 'off' || state === 'failed'
  const starting = state === 'starting'

  const request = useCallback(async (action: '' | '/start' | '/stop' = '') => {
    // 늦게 도착한 상태 조회가 최신 전원 명령의 결과를 덮어쓰지 않도록 한다.
    const current = ++revision.current
    if (action) {
      setBusy(true)
    }
    try {
      const response = await fetch(`/__dev/gpu${action}`, {
        method: action ? 'POST' : 'GET',
        headers: { 'X-Beyond-Dev': '1' },
        signal: AbortSignal.timeout(5_000),
      })
      if (!response.ok && response.status !== 409) {
        throw new Error()
      }
      const result: GpuStatus = await response.json()
      if (current !== revision.current) {
        return
      }
      setStatus(
        Object.hasOwn(labels, result.state) ? result : { state: 'unknown' },
      )
    } catch {
      if (current === revision.current) {
        setStatus({ state: 'unknown' })
      }
    } finally {
      if (action) {
        setBusy(false)
      }
    }
  }, [])

  useEffect(() => {
    if (busy) {
      return
    }
    let timer: number
    let active = true

    async function poll() {
      await request()
      if (active) {
        timer = window.setTimeout(poll, 1_000)
      }
    }

    void poll()
    return () => {
      active = false
      clearTimeout(timer)
    }
  }, [busy, request])

  function handlePowerClick() {
    if (canStart) {
      confirm.current?.showModal()
    } else {
      void request('/stop')
    }
  }

  function handleConfirmStart() {
    confirm.current?.close()
    void request('/start')
  }

  const toolbar = (
    <div className="gpu" data-state={state}>
      <div>
        <span className="gpu-state" role="status">
          DEV · L4 {labels[state]}
        </span>
        {detail && <small>{detail}</small>}
      </div>
      {(canStart || state === 'on' || starting) && (
        <button type="button" disabled={busy} onClick={handlePowerClick}>
          {starting ? <LoaderCircle size={15} /> : <Power size={15} />}
          {canStart ? 'L4 켜기' : starting ? '시작 취소' : 'L4 끄기'}
        </button>
      )}
      {['unverified', 'external', 'offline'].includes(state) && (
        <a href="https://modal.com/apps" target="_blank" rel="noreferrer">
          Modal 확인
        </a>
      )}
      <dialog ref={confirm} aria-labelledby="gpu-title">
        <h2 id="gpu-title">L4를 켤까요?</h2>
        <p>
          Modal에서 L4 한 장을 실행합니다. 사용 요금이 발생하며 모델 준비에 몇
          분이 걸릴 수 있습니다.
        </p>
        <p>
          준비 완료 또는 마지막 질문 후 10분이 지나면 자동으로 연결을 끊습니다.
          끄면 진행 중인 답변도 중단됩니다.
        </p>
        <p>
          GPU는 처리 중인 작업과 유휴 대기(60초)가 끝나면 해제됩니다. 그때까지
          요금이 발생할 수 있습니다.
        </p>
        <div>
          <button type="button" onClick={() => confirm.current?.close()}>
            취소
          </button>
          <button
            type="button"
            className="primary"
            onClick={handleConfirmStart}
          >
            실행하기
          </button>
        </div>
      </dialog>
    </div>
  )

  return <App available={state === 'on'} toolbar={toolbar} />
}

createRoot(document.getElementById('root')!).render(<DevApp />)
