# 외부 추론 모델과 평가 기록

## 2026-12-21 GPT-OSS 20B 직접 검증

- Modal L4 한 장, vLLM 0.27.1 공식 amd64 이미지, `openai/gpt-oss-20b` 리비전 `6cee5e81ee83917806bbde320786a8fb61efebee`를 사용했다.
- 중복 형식을 제외한 모델 파일 14개를 CPU에서 Modal Volume으로 캐시했다. 가중치 12.82 GiB, 모델 로드 메모리 13.8 GiB, 사용 가능한 KV 캐시 5.71 GiB였다. Marlin MXFP4 MoE와 TRITON_ATTN이 선택됐다.
- eager 모드, 최대 문맥 16,384, 동시 4 설정, GPU 활용 상한 0.90, 0~1 컨테이너, 유휴 60초를 사용했다. 추론 강도 low, 최대 생성 2,048토큰으로 요청했다.
- 캐시 준비 후 첫 질문 전송부터 UI에 새 대화 버튼이 나타날 때까지 188.390초(콜드 스타트 포함, 표본 1개)가 걸렸다. 공개 한국어 질문에 SSE token 이벤트 3개로 응답했다. 150초 초과 후 동일 경로 결과 GET도 성공했다.
- 검증 종료 후 관련 임시 앱과 컨테이너, 임시 토큰 정리를 확인했다. 웜 지연, TTFT, 동시 처리량 및 비용은 별도 측정이 필요하다.
- 이후 GPU Memory Snapshot을 적용한 배포 구성을 준비했다. 실제 스냅샷 생성·복원과 효과는 미측정이다. 현재 실행 옵션은 `inference/app.py`와 [기능 문서](features.md)를 참고한다.

## 비교 모델 후보 (조사 기록)

| 모델 | 비교할 항목 |
| --- | --- |
| `openai/gpt-oss-20b` | L4의 MXFP4 MoE 성능, Harmony 파싱, 한국어 품질 |
| `sokada4/Qwen3.8-27B-GPTQ-Int4` | W4A16, 가중치 약 17.7GiB, KV 캐시 여유와 긴 입력 지연, 커뮤니티 배포본 출처 |
| `Qwen/Qwen3-14B-AWQ` | INT4, 가중치 점유와 동시 처리량 |

[외부 L4 비교 벤치마크](https://huggingface.co/datasets/mayank-dubey-ai/l4-gpu-llm-benchmark-leaderboard)에서 동시 4개·입력 2K 기준 GPT-OSS와 Qwen GPTQ의 첫 토큰 중앙값은 각각 1.51초와 7.94초였다. 해당 결과는 외부 자료이며 위 직접 검증과 측정 조건이 다르다. 실제 도입 전 모델 리비전, 라이선스, 사용 정책, 런타임 호환성을 확인한다.

GPU 비용은 [Modal 요금](https://modal.com/pricing)과 계정 잔액을 실행 전에 확인한다.

## 후속 평가 제안

- 동일한 한국어 대화, Java/Spring 코드, 공개 문서 질의로 콜드·웜 기동, 첫 토큰 및 첫 표시 답변 지연, TPS, P95, 동시 처리량과 요청당 비용을 비교한다. 스냅샷·캐시·사전 실행 효과를 각각 측정한다.
- 공급자·배포본·채팅 템플릿별 지원 추론 강도를 검증해 요청 옵션으로 제공한다.
- 관리형 외부 API 후보는 Amazon Bedrock(ConverseStream, IAM, Guardrails, Knowledge Bases)과 Gemini Developer API다. 채택 여부와 비용 및 데이터 보관 정책은 미확정이다. [외부 전송 정책](dlp.md)을 적용한다.

참고 문서는 [Modal 메모리 스냅샷](https://modal.com/docs/guide/memory-snapshots), [vLLM 추론 출력](https://docs.vllm.ai/en/latest/features/reasoning_outputs/), [Bedrock 보관 정책](https://docs.aws.amazon.com/bedrock/latest/userguide/data-retention.html), [Gemini 약관](https://ai.google.dev/gemini-api/terms)이다.
