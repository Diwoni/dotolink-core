
# 도토링크 — 핵심 코드 발췌

SNS에 모아 둔 장소를 공유 한 번으로 지도에 저장해 주는 앱 **도토링크**의 서버 코드 중, 제가 직접 설계·구현한 부분만 골라 둔 저장소입니다.
서비스 전체 레포는 팀 비공개라서 그대로 공개하지 않고, 아래 세 가지 문제를 푼 코드와 측정 도구, 개발 하네스만 옮겼습니다. 이 저장소만으로는 빌드되지 않습니다.

| | |
|---|---|
| 기간 | 2026.07 – 2026.11 (iOS·Android 출시·운영) |
| 팀 | 3인 (DevOps 1 · FullStack 2) |
| 맡은 부분 | 백엔드·앱 — 장소 추출 비동기 파이프라인, 핵심 MVP(보관함·장소 상세·마이룸), AI 개발 하네스 |
| 지표 | 가입자 450명+ · 링크 추출 요청 2,100건 |
| 스택 | Java 21 · Spring Boot · PostgreSQL · React Native |

**이어서 볼 문서**

- [파이프라인 고도화](pipeline/HARDENING.md) — Worker 확장 전 동시 호출 한도, 접수 과부하, 종료 처리와 장애 수정 코드
- [실제 spec 읽는 법](harness/examples/INDEX.md) — 승인된 spec·work item·review 예시 5건

## 0. 서비스 아키텍처

<img width="2600" height="1830" alt="pinpop-unified-architecture" src="https://github.com/user-attachments/assets/fbde55d8-27bc-464f-b1f2-4a1be7bc131e" />


## 1. 100건 처리 시간 504초 → 124초: 메시지 브로커를 걷어내고 DB 작업 큐로

**발견.** 수집 단계를 바꿔 한 건 처리는 13초 → 5초로 줄었는데 100건 전체 시간은 그대로였습니다. 지연을 고정한 가짜 업체 서버로 Job마다 단계별 시각을 남겨 보니, 기다린 260초 중 250초가 *발행 대기*였습니다. Outbox Relay가 RabbitMQ로 5초에 한 건씩만 보내고 있었습니다.

**선택.** 브로커를 둔 이유(처리한 만큼만 받기, 발행 유실 방지, 깨진 메시지 격리)를 하나씩 따져 보니, Job 상태가 이미 PostgreSQL에 있어 DB와 Worker 설계로 옮길 수 있었습니다. Relay를 배치로 바꾸는 안은 "같은 Worker가 보내고 다시 받는" 구조를 그대로 남겨 택하지 않았습니다.

- Worker는 빈 슬롯 수만큼만 `FOR UPDATE SKIP LOCKED`로 선점하고 **바로 커밋**합니다. 외부 API를 기다리는 동안 잠금·연결을 쥐지 않습니다.
- 처리 도중 죽은 Worker의 Job은 다시 실행하지 않고 `PROCESSING_OUTCOME_UNKNOWN`(결과 불명, 사용자가 재시도 가능)으로 확정합니다. 유료 호출이 두 번 나가는 것보다 재시도가 낫다고 판단했습니다.
- 늦게 도착한 결과는 `processing_fence`·`lease_token`이 맞지 않으면 버립니다.

**결과.** 실제 링크 100건 504초 → 124초. Worker 40회 강제 종료에서 Job 유실 0건·유료 호출 중복 0건. 대가로 장애 한 번에 영향받는 Job이 1건 → 4건(슬롯 수)으로 늘었습니다.

| 코드 | 볼 곳 |
|---|---|
| [`ExtractionJobQueuePoller`](pipeline/job-queue/ExtractionJobQueuePoller.java) | 빈 슬롯 수만큼만 선점 (`queue.claim(free)`, 114행) |
| [`ExtractionJobQueueDispatchService`](pipeline/job-queue/ExtractionJobQueueDispatchService.java) | 선점 트랜잭션과 파이프라인 실행의 분리 |
| [`JdbcExtractionJobWorkerStore`](pipeline/job-queue/JdbcExtractionJobWorkerStore.java) | `skip locked` 선점(200행), fence·lease 검사(171행), 결과 불명 확정(321·1041행) |
| [`perf/`](perf/) | 측정 도구·조건·결과 ([작업 기록](perf/reports/PORTFOLIO-LOG.md), [강제 종료 실험](perf/reports/crash-recovery.md), [실제 링크 비교](perf/reports/real-compare.md)) |

> 실측에 쓴 Instagram 링크 목록(`real-inputs-100.json`)은 다른 사람의 게시글이라 이 저장소에 넣지 않았습니다.

## 2. 유료 API 호출 상한을 지키며 동시 처리 늘리기

**발견.** 요청 하나가 수집부터 지도 검색까지 전역 gate 하나를 쥐고 있어, 앞 요청이 지도를 검색하는 동안 다음 요청은 수집조차 시작하지 못했습니다.

**선택.** gate를 *전체 입장 상한*과 *provider별 permit(Bulkhead)*으로 나눴습니다.
- 다음 단계 permit을 기다리기 전에 이전 permit을 먼저 반납해 교착을 막았습니다.
- 외부 호출을 하나도 보내지 않은 단계에서만 BUSY로 거절합니다. 이미 돈이 나간 요청은 끝까지 처리합니다.
- 같은 게시글을 다시 요청하면 HTTP 500이 났습니다. 캐시가 있어 Gemini 단계를 건너뛰자 "Gemini 다음이 Kakao"라는 순서 검사에 걸렸고, 그 예외가 삼켜져 35초를 기다린 뒤 실패한 것이었습니다. 순서 검사는 그대로 두고, 건너뛴 단계를 `recordStageBypass`로 기록하게 했습니다. ([자세히](pipeline/HARDENING.md), 5번)
- Kakao 호출당 제한은 5초에서 4초로 낮추고, 이미 보낸 호출은 끊지 않고 끝나게 했습니다. 25초 단계 마감 안에서 보낸 호출이 스스로 끝날 여유를 두기 위해서입니다.

| 코드 | 볼 곳 |
|---|---|
| [`BoundedProviderConcurrencyCoordinator`](pipeline/admission/BoundedProviderConcurrencyCoordinator.java) | 입장 대기열(214행~), 입장 판정(661행), provider permit 획득·반납 |
| [`ProviderConcurrencyProfile`](pipeline/admission/ProviderConcurrencyProfile.java) | 입장 상한·provider별 permit 수 |
| [`PlaceLookupCommand`](pipeline/admission/PlaceLookupCommand.java) · [`KakaoLookupDispatcher`](pipeline/admission/KakaoLookupDispatcher.java) | 호출당 4초 제한·마감 전 1초 여유(22–23행), 이 값을 쓰는 지도 검색 디스패처 |
| [설계 spec](harness/examples/place-resolution-provider-scoped-concurrency/spec.md) | 이 변경의 승인된 spec 원문 |

## 3. 장소 자동 저장률 24% → 66%: 틀린 장소는 막고 놓치는 장소는 줄이기

**발견.** "있는 장소인데 안 나와요"와 "저장된 곳이 실제와 달라요"가 동시에 들어왔습니다. 틀린 장소는 지도 전체를 못 믿게 만들어 더 치명적이라고 봤습니다.

**선택.**
- LLM이 값마다 원문 인용을 함께 내고, 서버는 그 인용이 원문에 그대로 있고 값을 포함할 때만 확정합니다.
- 주소만 있는 후보는 지역뿐 아니라 도로명+건물번호(또는 지번)까지 원문과 맞아야 남깁니다. 다른 지역이 확실할 때만 제외하고, 애매하면 사용자에게 묻습니다.

**결과.** 같은 게시글 100건에서 자동 저장 비율 24% → 66%.

| 코드 | 볼 곳 |
|---|---|
| [`EvidenceValidator`](pipeline/verification/EvidenceValidator.java) | 인용이 원문에 있고 값을 포함하는지 검사 |
| [`RegionMatchPolicyV2`](pipeline/verification/RegionMatchPolicyV2.java) | 지역 충돌·불일치 판정, 도로명·지번 번호 대조 |

## 4. AI 에이전트 개발 하네스

AI 코딩 에이전트에게 구현을 맡기되, 승인되지 않은 범위로 번지지 않게 하는 개발 절차입니다. 변경 위험도를 4등급으로 나누고, 등급별로 사람이 승인해야 구현이 시작됩니다. 자세한 구조는 [harness/README.md](harness/README.md)에 정리했습니다.

## 폴더

```
pipeline/   작업 큐·입장 제어·장소 검증, 공유 permit·과부하·종료 처리, 장애 수정 코드와 테스트
perf/       가짜 업체 서버, 측정 실행기, 조건 행렬, 결과 보고서·그림
harness/    SDD 규칙, 역할 계약, 에이전트·스킬 정의, 검증 스크립트, 실제 spec 예시
```
