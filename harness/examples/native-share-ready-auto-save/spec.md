# Spec: 공유 링크의 확정 장소 자동 저장과 선택 필요 알림

Status: Reviewed
Change class: high-risk

Approval: Approved
Approved by: diwoni
Approved at: 2026-11-09T05:15:43Z
Approval reference: 2026-11-09 active owner conversation — “이 세션의 공유 링크 자동 저장 V49 … V48 병합되면 rebase 해서 … 구현만 먼저” 지시와 Native `frontend/apps/native/src/features/auth/auth-runtime.ts` 경로 추가 질문에 대한 “파일 추가 승인”, 이어서 기존 `frontend/apps/native/src/features/auth/auth-runtime.test.ts` 1개 테스트를 v3 응답·hybrid 헤더에 맞추는 경로 추가에 대한 “테스트 파일 추가 승인”. 기존 제품/API/보안 계약과 사진 복구 V48 → 자동 저장 V49 → 네이버 목록 V50 순서는 유지한다. source 준비와 응답 타입·frozen mode 전달 경로만 보완하며 기존 로그인·토큰·권한 정책은 변경하지 않는다. 실제 선행 V48에 대한 통합 검증, W1/W2 Work PR·독립 evidence·병합 순서, 실제 DB/provider/APNs/배포의 별도 승인은 그대로다. Approved at은 Main의 승인 기록 UTC 시각이다.

Owner: diwoni
Related issue: Unnumbered owner request — 공유 링크 하이브리드 자동 저장
Created at: 2026-11-06T09:19:00Z
Feature slug: `native-share-ready-auto-save`
Surfaces: backend, infra, native, repository, shared
Affected domains: ai-extraction, auth-identity, information-card, input-sources, map-location, ops-observability, place-event-data
Implementation ref: 9b98d4fe437b2ebd817763f96449c7a8e5bee231

Execution approval: Pending
Execution approved by: N/A
Execution approved at: N/A
Execution scope: Repository source와 disposable DB·loopback·합성 Native 검증. 실제 사용자 DB migration, provider/APNs 호출, 운영 배포와 TestFlight 업로드는 이 명세의 구현 승인과 분리한다.
Execution command: N/A

Review required: verifier+reviewer
Review result: Pass
Reviewed by: pinpop-reviewer.review_auto_save_preparation
Reviewed at: 2026-11-09T11:42:31Z

## Intent

링크를 공유한 뒤 앱을 다시 열거나 후보 선택 버튼을 누르지 않아도, 글의 모든 장소가 각각 하나의 안전한 후보로 확정되면 서버에서 개인 장소 저장까지 완료한다. 부분 결과·복수 후보·후보 없음은 기존 선택/직접 찾기 흐름을 사용한다. 저장 결과에 맞는 푸시와 기존 알림함을 제공하고 지도 홈에는 미확인 수동 처리 결과만 안내한다.

Planning base: `93bc4b3370930461d4a02dd24e3179f0f7259804` — 2026-11-09 원격 fetch로 확인한 origin/develop. 최초 승인과 spec PR #2297의 제품 계약 및 #2307의 자동 저장 V49 번호를 유지한다. #2307에서 잘못 기록한 선행 기능을 실제 Approved [공용 사진 다운로드 복구 명세](../shared-image-download-recovery/spec.md)의 `V48__support_shared_photo_scoped_retry.sql`(Work PR #2300)로 바로잡는다. [네이버 저장 목록 가져오기](../naver-saved-place-import/spec.md)는 최신 #2308 명세의 V50이며 자동 저장 W1의 선행 조건이 아니다. 사용자는 이 번호 순서와 오류 설명 뒤 “자동 저장을 V49로 하고 V50을 네이버 저장목록 가져오기로 ... 빠르게 수정해”라고 지시했다. 두 Work는 완료 계보가 없는 Planned 상태를 유지하며 source 없는 정정 spec PR을 먼저 develop에 병합한다.

현재 Job의 `READY`는 후보가 하나 이상 있다는 뜻이므로 PARTIAL·복수 후보도 포함한다. 기존 durable selection은 source projection의 전체 status/contextStatus를 보존하지 않는다. 따라서 Job status나 총 candidateCount만으로 자동 저장을 결정하지 않는다. TestFlight에 포함됐던 PR2296의 홈 배너는 이 planning base에 미병합이며, 해당 작업을 선행 병합으로 가정하지 않고 아래 W2가 필요한 UI를 현재 base에 반영한다.

## Scope

- NAVER_V1 공유/비동기 접수의 명시적 hybrid 계약, 서버 자동 저장 완료 기록, 기존 수동 저장과 중복 방지.
- iOS Share Extension, Native host의 공유·붙여넣기 비동기 접수와 retry, Android의 기존 host 공유 진입.
- 저장 완료 푸시·알림함 문구·cold/warm 진입, 미확인 선택/직접 찾기 홈 배너.
- V49 additive migration, 기존 single JDBC runtime과 Worker의 좁은 저장 core 구성, dev/prod migration package 및 실제 검사 소비자.
- 구앱·기존 Job·기존 v3 no-header wire와 producer rollback 호환.

## Non-goals

- 추출 모델/prompt·검색 순위·provider 비용/동시성/coverage 정책 변경, 새 provider와 자동 재추출.
- PARTIAL 글에서 확정된 일부 행만 자동 저장하거나, 주소만 있는 결과·PROVISIONAL·사용자 확인 필요 identity를 자동 확정.
- 과거 READY 결과의 일괄 저장/backfill, 사용자 메모·기존 장소 설명 자동 교체, 삭제한 장소의 background 재생성.
- 신규 Web UX, 알림함 디자인 재작업, 새 앱/서버 환경변수나 기능 flag, Android remote push 신규 구현.
- 라이브 호출·공유 DB 적용·실기기 설치·스토어 심사/배포. 별도 활성 실행의 성공을 source 검증으로 대신하지 않는다.

## Requirements

- R1. 신버전의 NAVER_V1 공유 접수는 `X-PinPop-Extraction-Completion: hybrid-v1`로 동작을 요청한다. 새 서버는 이 값과 없는 값만 허용한다. fresh create/share에서 없음은 기존 MANUAL이다. retry의 effective mode는 R2처럼 parent를 상속한다. 기존 `X-PinPop-Place-Contract: neutral-v2`·quality/profile 의미를 바꾸지 않는다. 이 header는 빌드 환경 flag나 사용자 권한이 아니라 versioned request 계약이며 새 Native 코드가 명시적으로 보낸다. 새 서버 배포 뒤 앱을 배포한다.
- R2. 접수 당시 effective completion mode를 Job의 companion completion record에 불변으로 저장하고 owner/request idempotency digest에 결속한다. MANUAL의 기존 HMAC purpose·bytes는 그대로 유지하고 HYBRID만 새 purpose/version에 mode를 결속한다. 같은 key/body/mode replay는 기존 receipt를 반환하고 mode 변경은 conflict다. 기존 pending share journal은 원 header/body/key를 유지하며 업데이트 후 HYBRID로 바꾸지 않는다. retry는 새 요청이며 parent의 frozen mode를 상속한다. retry header는 응답 계약 선택이며 parent mode를 바꾸는 요청이 아니다. 구앱의 no-header retry도 parent mode를 임의 변경하지 않으며 신앱의 header가 있는 MANUAL parent retry도 MANUAL 그대로다. 동일 retry request의 header 유무 변화는 응답 협상만 바꾸며 frozen parent의 mode conflict를 만들지 않는다. 과거 Job의 mode는 MANUAL이다.
- R3. 자동 저장 eligibility는 durable encode 이전의 검증된 Naver SourceProjection에서 동결한다. 전체 `status=READY`, `contextStatus=SUCCEEDED`, 장소 행 1..10개, 모든 행 `identityKind=NAMED`, `lookup.status=SINGLE` 및 후보 정확히 1개, 행/전체 recovery `NONE/NONE`, lookup 실패/진단·불완전/한도 초과·근거 충돌·미해결 지역/층·호 충돌 없음, current epoch/저장 권리·명확한 identity를 모두 요구한다. 현재 모든 nonempty lookup에 true인 `requiresSelection`을 자동 저장 판정으로 재사용하지 않는다. 총 후보가 1개라도 다른 미해결 행이 있으면 자동 저장하지 않는다.
- R4. 글에 서로 다른 장소가 N개 있고 각 행이 R3을 만족하면 N개를 한 배치로 저장한다. 중복 행은 기존 identity/source binding 규칙으로 동일 카드에 수렴하고 개수는 distinct committed card ID 기준이다. 행 하나라도 PARTIAL·복수 후보·후보 없음·주소형·identity 확인 필요이면 글 전체를 ACTION_REQUIRED로 보낸다. 임의 첫 후보 선택·부분 행 자동 저장은 없다.
- R5. Worker는 이미 접수된 owner/epoch/Job/result revision/digest에 결속된 내부 handoff만 사용한다. 기존 Naver batch 저장의 검증·identity recheck·source 정보 선택·카드/source/selection binding·보상·후속 보강 예약·receipt core를 공통으로 재사용한다. 공개 저장 API/proof 검증을 느슨하게 하지 않으며 extension은 저장 API나 host credential을 얻지 않는다. 저장 과정에서 추가 provider 호출은 하지 않는다. 기존 저장 뒤 보강은 기존 예산/flag 안의 durable 예약만 유지한다.
- R6. 기존 completion transaction 안에서 result·terminal Job·자동 저장 receipt·카드/source·보상/보강 outbox·completion metadata·알림과 완료 push delivery가 원자적으로 commit된다. 순서는 runtime epoch → device coordination → ACTIVE owner 보호 → Job/result → 기존 카드/identity 잠금이며 수동 저장과 역순 잠금을 만들지 않는다. provider/APNs/network는 transaction 밖이다. 저장 실패 또는 preflight에서 기존 설명 CHOOSE·identity conflict·revision conflict가 나오면 전체 auto-save 저장 영역을 되돌린 뒤 ACTION_REQUIRED로 확정한다. 예상치 못한 SQL/commit 결과 불명은 전체 transaction 결과 재조회로 확인하고 결과 확인 전 완료 알림을 만들지 않는다. committed receipt를 읽으면 기존 성공으로 종료한다. 미commit이 확인되고 같은 메모리의 immutable projection·live lease/deadline이 남아 있을 때만 동일 completion transaction을 추가1회 재시도한다. bytes/fence를 잃거나 재확인이 기존 processing deadline 안에 끝나지 않으면 기존 PROCESSING_OUTCOME_UNKNOWN/FAILED와 UNAVAILABLE로 종결하고 provider를 재실행하거나 무한 PENDING을 만들지 않는다.
- R7. 자동 저장용 내부 receipt/selection binding은 owner+epoch+jobId+resultRevision+동결한 선택 digest에 유일하게 결속한다. broker redelivery·completion 재시도·동시 manual save·중복 공유·HTTP 응답 유실·앱 재진입에서 카드·source 링크·보상·후속 예약·완료 delivery가 중복되지 않는다. unknown commit은 같은 operation을 재조회하며 새 key나 유료 provider 재실행으로 해결하지 않는다. 이미 완료된 receipt를 재실행하여 삭제/변경한 카드를 복구하지 않는다.
- R8. 저장 완료는 별도 completion 상태이며 Job의 기존 enum을 바꾸지 않는다. PARTIAL/복수 후보/후보 없음/저장 확인 필요는 ACTION_REQUIRED, 자동 저장 receipt commit은 AUTO_SAVED다. 처리 중·만료/권리 철회·ordinary FAILED는 별도 의미를 유지한다. legacy MANUAL은 기존 선택 흐름이다. 저장 성공과 후보 추출 성공을 혼동하지 않는다.
- R9. 권리/epoch 변경·owner 탈퇴·정지·retention 철회·Job 만료·lost fence에서는 새 자동 저장과 성공 푸시를 금지한다. 이미 저장한 개인 카드의 생명주기는 기존 카드/탈퇴 계약을 따르며 Job 24시간 만료가 정상 저장 카드를 삭제하지 않는다. completion 기록은 Job의 기존 24시간 결과/48시간 content-free tombstone 보존 상한 안에 정리한다. 보안/권리 오류를 후보 없음으로 바꾸지 않는다.
- R10. AUTO_SAVED commit 뒤 matching active device generation이 hybrid push를 지원할 때만 완료 푸시를 만든다. title은 기존 `도토링크`, body는 `추출완료! 장소가 자동으로 저장되었어요!`다. 저장이 모두 기존 동일 연결의 재확인이면 `추출완료! 이미 저장된 장소예요.`로 구별한다. ACTION_REQUIRED는 현재 추출 완료/실패 푸시와 수동 선택 의미를 유지한다. 자동 저장과 선택 요청 푸시를 같은 완료에 둘 다 만들지 않는다.
- R11. 새 push는 strict `native-extraction-notification.v2`/`EXTRACTION_SAVED`이며 payload는 기존 `aps`, `schemaVersion`, `type`, random `resumeId`만 사용한다. 장소 수·이름·원문 URL·card/job/owner ID는 넣지 않는다. device 등록 PUT의 같은 hybrid header를 지원 capability로 저장하고 접수 시 device generation과 함께 동결한다. capability 없는 등록·downgrade·generation 변경에는 새 type을 전송하지 않는다. 등록 capability 변경은 generation fence에 반영한다. 기존 push v1 reader·attempt/timeout/취소와 token/owner 보호를 유지한다. 푸시 권한이 없어도 자동 저장과 알림함은 정상 동작한다.
- R12. READY·PARTIAL 완료 푸시 tap은 앱을 일반 실행/복귀시키며 알림함이나 후보 선택 화면으로 자동 이동하지 않는다. cold start는 기존 인증/초기 진입 gate 뒤 기본 지도 홈, warm/background 복귀는 현재 안전한 화면·진행 중 입력을 유지한다. 앱 실행/복귀 자체는 resolver 네트워크 응답을 기다리지 않는다. offline/조회 실패에는 화면을 유지하고 결과·읽음을 추정하지 않는다. 앱 인증 복구 → opaque resume resolver → fresh Job/completion 확인은 상태 갱신용이며 result/save API 호출이나 읽음 ACK를 발생시키지 않는다. fresh AUTO_SAVED, Job READY 또는 ACTION_REQUIRED/PARTIAL_RESULT가 이 앱 진입 대상이고 늦은 processing push도 현재 결과가 이 조건이면 동일하게 처리한다. partial·복수 후보의 선택은 사용자가 홈 배너 또는 알림함 action을 눌렀을 때만 시작한다. NO_CANDIDATE/ordinary FAILED 등 그 외 푸시의 기존 복구 routing은 유지한다. foreground arrival는 현재 작업을 강제 이탈시키지 않고 서버 상태와 badge/list를 갱신한다. cold/warm/background·로그아웃/계정 전환·중복 tap은 기존 owner/epoch/session/foreground fence를 유지한다.
- R13. 기존 Native 알림 행 컴포넌트와 디자인을 재사용한다. AUTO_SAVED에는 `장소가 N곳 저장되었어요.`를 표시하고 `장소 선택하기`를 제거한다. N은 committed distinct card 수이며 후보 수가 아니다. created/new-link가 모두 0인 재확인은 `이미 저장된 장소 N곳을 확인했어요.`로 표시한다. ACTION_REQUIRED·legacy MANUAL에는 기존 후보 선택/직접 찾기 동작을 유지한다. 실제 알림 행/결과가 표시된 revision만 기존 read ACK로 처리한다.
- R14. 지도 홈 배너는 미확인(unread), 유효·미dismissed, actionable 결과만 대상으로 한다. partial·복수 후보·후보 없음·안전한 저장 실패/확인 필요가 포함되며 AUTO_SAVED·처리 중·expired/철회 결과는 제외한다. legacy MANUAL READY는 자동 저장하지 않고 미확인 선택 대상으로 유지한다. 과거 요청의 unread 의미를 보존하므로 후보 화면을 실제로 확인한 뒤 저장하지 않고 나와도 해당 revision 배너는 숨겨진다. 지속적인 미저장 작업 관리 기능은 추가하지 않는다.
- R15. 배너는 기존 승인된 연한 밤색 UI를 재사용한다. 선택 가능 결과는 `장소 후보를 선택하고 저장하세요`, 후보 없음/직접 찾기 복구는 `장소를 직접 찾아 저장하세요`로 구별한다. 여러 건이면 서버가 고른 가장 최근 actionable 결과로 연결한다. 새 자동 저장 알림이나 첫 페이지 50개에 가려 오래된 actionable 결과가 누락되지 않도록 summary가 전체 유효 owner 범위의 unreadActionRequiredCount/actionRequiredHighlight를 제공한다. 검색·후보 preview·상세/다른 overlay가 활성화된 동안 배너는 숨기며 검색 카드와 지도 버튼을 가리지 않는다. 배너 표시 자체는 read/dismiss/save/search를 호출하지 않는다.
- R16. AUTO_SAVED를 새로 관측하거나 foreground/홈에 복귀하면 기존 보관함·최근 저장 장소·지도 marker 조회를 invalidate/refresh한다. 앱 안에서 저장을 한 번 더 호출하거나 optimistic 가짜 카드를 만들지 않는다. 같은 completion receipt 관측은 한 번만 처리하고 fetch 실패는 정상 재조회로 복구한다. background 자동 저장을 Native의 수동 `card_saved` 분석 이벤트로 중복 기록하지 않는다.
- R17. V49과 runtime 준비가 된 서버가 신계약을 지원한다. 준비가 없거나 HYBRID를 안전하게 처리할 수 없으면 opt-in 신규 접수를 기존 typed FEATURE_UNAVAILABLE로 거절하고 MANUAL로 몰래 낮추지 않는다. 새 클라이언트도 실패 시 무header 재요청으로 전환하지 않는다. no-header의 기존 요청/응답과 기존 Job drain/read는 유지한다. 새 환경변수/flag는 만들지 않는다.
- R18. 기존 앱은 동일 계정의 hybrid Job도 기존 strict v2/v4 형태로 읽는다. AUTO_SAVED는 기존 READY로 투영되며 구앱이 수동 선택 저장을 해도 기존 source-context binding/committed receipt로 ALREADY_SAVED에 수렴하고 중복 카드·보상·덮어쓰기가 없다. 구앱에는 새 문구/홈 배너 UX를 약속하지 않는다. 신버전 reader는 legacy/new를 명시적으로 파싱하며 알 수 없는 값·contradictory count/outcome·profile/epoch mismatch를 거부한다.
- R19. 이 successor는 기존 native-map-home-extraction-banner-removal의 R1/R3·홈 배너 부재 의무와 native-async-extraction-push의 모든 READY가 수동 선택이라는 의무 및 READY·PARTIAL 완료 푸시가 특정 내부 화면을 자동 여는 의무를 위 범위에서 전향 대체한다. 기존 명시 수동 저장, 보안, source/identity/권리, 읽음, retention, provider-once, Android 공유와 fallback은 보존한다. 과거 spec/work/evidence를 수정하지 않는다.

## API / Data / UI Contract

**Completion wire**

- 협상 대상은 기존 `/api/v3/extraction-jobs` create/list, job status/progress/result/retry, `/api/v3/native-share-ingestions`, `/api/v3/native-notifications/extractions`·summary·resolutions다. read ACK/dismiss는 기존 mutation 의미를 유지한다. Native device capability는 기존 `PUT /api/v1/native-notifications/devices/{installationId}`의 hybrid header로만 확장한다. v1/v2 추출 생산과 Web은 MANUAL을 유지한다. endpoint probing이나 새 public endpoint는 없다.
- HYBRID reads: `extraction-job.v3`, `extraction-job-list.v3`, `extraction-job-progress.v3`, `native-extraction-notification-list.v3`, `native-extraction-notification-summary.v3`, `native-notification-resolution.v3`. 기존 v2 필드는 유지하고 Job/notification item에 아래 completion object를 더한다. list/progress nested Job도 v3다. absent header는 기존 schema/필드 집합 그대로다. 모든 private 응답은 no-store와 PinPop-Server-Time을 유지하고 header variation을 캐시하지 않는다.
- `completion`의 exact keys는 `schemaVersion`, `mode`, `outcome`, `reason`, `savedPlaceCount`, `createdPlaceCount`, `newlyLinkedPlaceCount`다. schemaVersion=`extraction-completion.v1`, mode=`MANUAL|HYBRID`, outcome=`PENDING|ACTION_REQUIRED|AUTO_SAVED|UNAVAILABLE`. reason은 null 또는 `MANUAL_SELECTION|PARTIAL_RESULT|MULTIPLE_CANDIDATES|NO_CANDIDATE|IDENTITY_REVIEW|SOURCE_INFORMATION_REVIEW|SAVE_REJECTED|RECOVERY_REQUIRED|RESULT_UNAVAILABLE`이다. PENDING/AUTO_SAVED는 reason=null, UNAVAILABLE는 RESULT_UNAVAILABLE, ACTION_REQUIRED는 나머지 사유 하나다. 사유 우선순위는 PARTIAL_RESULT → NO_CANDIDATE → MULTIPLE_CANDIDATES → IDENTITY_REVIEW → SOURCE_INFORMATION_REVIEW → SAVE_REJECTED → RECOVERY_REQUIRED이며 legacy MANUAL terminal 선택에는 MANUAL_SELECTION을 사용한다.
- 세 count는 정수0..10이며 AUTO_SAVED에서만 savedPlaceCount>=1이다. created/newlyLinked는 각각 distinct 신규 카드/기존 카드에 신규 source 연결 수로 서로 겹치지 않고 합계는 savedPlaceCount 이하이다. 나머지 outcome은 모두0이다. AUTO_SAVED는 HYBRID·READY·terminal receipt와만 조합한다. QUEUED/PROCESSING은 PENDING, 만료/권리 철회/접근 불가 결과는 UNAVAILABLE이며 저장 성공을 취소했다는 의미가 아니다. 아래 표로 ordinary FAILED와 복구 결과를 구분하며 조회 transport/contract 오류는 새 completion 상태를 만들지 않는다. legacy MANUAL의 READY는 MANUAL_SELECTION이고 후보 없음/실패/만료는 아래 같은 안전한 복구 구분을 사용한다.

| Fresh result condition | Completion / reason | 앱 내부의 명시적 확인/복구 |
| --- | --- | --- |
| QUEUED / PROCESSING | PENDING / null | 기존 진행 상태 |
| 전체 eligibility 및 원자적 receipt commit | AUTO_SAVED / null | 알림함 저장 결과 |
| 부분 결과·SOURCE_INCOMPLETE·context 미완성 | ACTION_REQUIRED / PARTIAL_RESULT | 기존 후보 선택·부족한 행 직접 찾기 |
| NO_CANDIDATE | ACTION_REQUIRED / NO_CANDIDATE | 유효 source 결과의 직접 찾기, typed RESULT_EMPTY이면 기존 지도 직접 찾기 fallback |
| 복수 후보 | ACTION_REQUIRED / MULTIPLE_CANDIDATES | 후보 선택 |
| 주소형·미확정/PROVISIONAL identity·removed 카드 복구·region/층/호 충돌 | ACTION_REQUIRED / IDENTITY_REVIEW | 기존 명시 확인·직접 찾기; 임의 재생성 없음 |
| 기존 설명 CHOOSE·revision 확인 필요 | ACTION_REQUIRED / SOURCE_INFORMATION_REVIEW | 기존 유지/대체 명시 선택 |
| 명확히 rollback된 저장 실패 | ACTION_REQUIRED / SAVE_REJECTED | 보존된 후보에서 수동 저장/재시도 |
| ordinary FAILED이며 기존 reader가 허용하는 유효 recovery envelope 존재 | ACTION_REQUIRED / RECOVERY_REQUIRED | 기존 후보/직접 찾기 복구 |
| FAILED 결과 없음·결과 무결성/권리 거부·만료·철회 | UNAVAILABLE / RESULT_UNAVAILABLE | 알림함/기존 실패 안내, 기존 typed 실패의 지도 직접 찾기 CTA는 유지하되 홈 후보 배너는 제외 |

- HYBRID selection outer wrapper는 `extraction-job-selection.v5`이며 exact outer keys는 현재 v4와 같은 schemaVersion/profile/dataEpoch/job/result다. job만 v3이고 result는 현재 `extraction-job-selection.v4` payload/검증/제한/proof를 그대로 사용한다. 직렬화된 nested result의 schemaVersion도 v4다. 신규 AUTO_SAVED UI는 이 result를 열거나 재저장하지 않는다. 기존 v4 reader는 별도로 보존한다.
- 신규 summary는 기존 counts/highlight에 `unreadActionRequiredCount`, `actionRequiredHighlight`를 추가한다. 후자는 null 또는 completion을 포함한 동일 notification item이며 count0 iff null이다. 최신 occurredAt/jobId 정렬과 expiry·dismiss·owner/epoch/read 필터를 기존 목록과 일치시킨다. unread count는 저장 알림도 포함하고 actionable count만 분리한다.
- 신규 resolution은 기존 v2 필드와 `completion`, `target`을 갖는다. target=`APP_ENTRY|INBOX|RESULT`; fresh AUTO_SAVED·Job READY·ACTION_REQUIRED/PARTIAL_RESULT는 APP_ENTRY, 그 외 UNAVAILABLE는 INBOX, 나머지 actionable/processing은 기존 fresh Job 흐름의 RESULT다. APP_ENTRY는 일반 앱 실행/복귀이며 내부 화면 이동 명령이 아니다. 앱은 resolver hint만으로 저장/페이지를 확정하지 않고 fresh Job을 확인하며, READY·PARTIAL이면 legacy push의 기존 hint보다 APP_ENTRY를 우선한다. 명시적인 홈 배너/알림함 action에는 push target을 적용하지 않고 기존 후보 선택/직접 찾기를 사용한다. grant/share/device receipt body와 기존 read/dismiss 204는 그대로다.
- HTTP/header/body/selection/response cap, UUID·timestamp·strict parsing, authenticated owner와 CSRF/Bearer 분리는 기존 계약을 유지한다. header invalid는 기존 REQUEST_INVALID, 미준비는 FEATURE_UNAVAILABLE, request-mode mismatch는 기존 idempotency conflict다. 새 mode 때문에 raw source를 다시 전송/수집하지 않는다.

**Persistence and architecture**

- `infra/postgresql/sql/V49__add_extraction_auto_save.sql` 하나로 `pinpop.extraction_job_completions` companion table, device hybrid capability, EXTRACTION_SAVED delivery와 관련 CHECK/unique/FK/ACL을 추가한다. companion은 신규 HYBRID Job에만 admission transaction에서 생성한다. owner/job/epoch 및 immutable mode=`HYBRID`, policy=`hybrid-v1`, stable operation key와 pending→terminal outcome/reason/counts/eligibility/receipt binding/completedAt을 보관한다. PENDING에서는 result revision/digest/receipt/completedAt이 null이고 count는0이며 terminal에서 검증된 값과 결과를 한 번 확정한 뒤 immutable하게 유지한다. PK는 job_id, owner/epoch/job FK와 owner/epoch/operation unique는 한 Job의 한 결과·한 receipt를 강제하고 기존 Job FK·owner cascade/cleanup을 따른다. row 없는 기존 Job은 MANUAL로 읽으며 기존 Job status CHECK를 바꾸지 않는다. runtime은 필요한 SELECT/INSERT·terminal column UPDATE만 가지며 schema/history/권한 변경 권한은 migrator에 남긴다. 현재 V1–V48 원문/checksum과 existing rows는 보존한다. 구 Job은 MANUAL/auto-save 미실행이며 모든 과거 READY backfill은0이다. V49 predecessor 검사는 실제 병합된 사진 복구 V48 `V48__support_shared_photo_scoped_retry.sql`의 exact script/checksum·성공 이력을 사용한다. V48 SQL을 이 Work에서 복사·수정하거나 placeholder로 채우지 않는다. 기존 V48 provision/readiness와 dev/prod/local/GoCD/CI 소비자를 보존하면서 V49를 추가하고 exact chain·catalogue·최소 ACL 및 checksum 기대값을 함께 검증한다. V49 번호가 다시 충돌하면 임의 재번호 없이 명세를 보완한다.
- completion record에는 owner/epoch/job/result revision·선택 digest·동결 receipt key·결과 count/outcome만 보관하고 provider 원문/credential을 복제하지 않는다. Job과 owner FK/cleanup을 따르며 content-free replay에는 source/card payload를 남기지 않는다. 저장 receipt의 기존 유효 기간/삭제·중복 방지 의미를 줄이지 않는다. 만료·철회에 따른 UNAVAILABLE projection은 과거 AUTO_SAVED receipt/count를 수정하는 전이가 아니다.
- `extractionjob`의 좁은 auto-save outbound port와 새로운 `extractioncompletion` coordinator를 둔다. coordinator의 application은 savedplacecard의 새 internal auto-save inbound use case를 호출하고 기존 수동 API와 공통 batch core를 사용한다. extractionjob은 savedplacecard/coordinator concrete type을 import하지 않는다. 기존 savedplacecard→extractionjob public authority 방향을 보존하여 cycle을 만들지 않는다.
- ADR0005의 좁은 명시 예외: extractioncompletion의 bootstrap adapter만 extractionjob의 해당 outbound port를 구현/바인딩할 수 있다. 다른 cross-feature infrastructure/domain/outbound import 허용으로 확대하지 않는다. transaction/savepoint와 wiring은 bootstrap이 소유하고 application/domain은 framework-free다. adapter는 public use-case 값만 명시적으로 변환하며 raw store 직결은 없다.
- ADR0014의 Worker 저장 bean 금지는 NAVER_V1 HYBRID의 내부 save core/readiness에만 전향 대체한다. Worker에 공개 SavedPlace controller, API `SaveNaverPlaceBatchUseCase`, 공개 proof 발급/조회 서비스와 Web API를 로드하지 않는다. 기존 single DataSource/JdbcClient/transaction manager를 재사용하고 새 credential/role/pool을 만들지 않는다. runtime isolation negative/positive 검사로 정확한 내부 seam만 허용한다.
- Shared는 strict wire와 pure outcome/banner/routing 정책만 소유한다. Native App은 feature public entry 조합만 하고 알림 UI·request·state는 해당 feature에서 구현한다. Web runtime/DTO 동작은 변경하지 않으며 Shared 변경의 강제 consumer 검사를 유지한다.

**UI and security**

- 알림함은 현재 컴포넌트 디자인을 유지한다. 홈 배너만 연한 밤색 기존 시안/토큰을 사용하며 VoiceOver/TalkBack label에 행동을 포함하고 최소44dp hit target·글자 확대·reduced motion을 지원한다. 서버 오류에는 성공/빈 결과를 만들어 표시하지 않는다.
- API auth·owner/epoch·current rights·same-subject locking·source identity·공용 Local observation/private 카드 분리를 보존한다. automatic user-card 저장은 새 공용 canonical 사실 승격이나 provider license 확장이 아니다.
- 관측은 낮은 cardinality의 mode/auto-save outcome/reason 및 숫자 count/latency만 사용한다. raw URL·원문·proof·token·계정/장소/receipt ID를 일반 로그/analytics에 추가하지 않는다. 진단 실패가 저장 결과를 바꾸지 않는다.

## Domain Impact

Domain references:
- `docs/rules/domains/README.md`
- `docs/rules/domains/input-sources.md`
- `docs/rules/domains/ai-extraction.md`
- `docs/rules/domains/place-event-data.md`
- `docs/rules/domains/information-card.md`
- `docs/rules/domains/auth-identity.md`
- `docs/rules/domains/map-location.md`
- `docs/rules/domains/ops-observability.md`

Handoff impact:
- input-sources -> ai-extraction: 신규 공유 의도에 frozen hybrid mode를 결속하며 source access/수집·provider-once는 유지한다.
- ai-extraction -> place-event-data: 전체 quality와 단일 검증 후보·identity/권리 검사를 넘기며 일부 행을 생략하거나 유사 장소를 자동 merge하지 않는다.
- place-event-data -> information-card: 모든 행의 검증이 통과한 경우에만 기존 private 저장 core를 사용하고 사용자 설명·메모를 자동 대체하지 않는다.
- auth-identity -> information-card: 접수 owner·current ACTIVE/epoch와 withdrawal/rights fence가 background 저장에도 동일하게 적용된다. extension 권한은 접수만 유지한다.
- information-card -> map-location: commit된 receipt 이후 조회 갱신과 actionable unread 배너만 연결하며 정확한 사용자 위치를 새로 수집하지 않는다.
- information-card -> ops-observability: 후보 추출/저장 성공·재확인·manual fallback을 별개 enum으로 관측한다. Ops가 자동 저장 eligibility를 결정하지 않는다.

Deviations:
- information-card: 신규 hybrid 공유의 확정된 private 저장은 별도 후보 화면 확인을 생략한다. public fact/canonical 승격은 아니다. | Reason: 사용자가 모든 행이 확정된 글은 공유만으로 저장되도록 요청했으며 partial/불명확 결과와 기존 사용자 설명은 수동 확인을 보존한다. | Authority: this spec
- information-card: ADR0005/0014의 좁은 coordinator/bootstrap·Worker 저장 예외를 위 Architecture 계약으로 한정한다. | Reason: 앱이 닫혀 있어도 기존 개인 저장 core를 재사용하되 extractionjob과 savedplacecard의 순환 의존 및 Worker 공개 API 구성을 피해야 한다. 공통 layer 규칙은 완화하지 않는다. | Authority: this spec

No affected domain reason: N/A

CBT impact: 이번 V49 정정은 migration predecessor와 source 병합 순서만 바꾸며 기존 domain handoff·deviation과 사진 복구 V48의 실행 정책·catalogue·권한을 유지한다. 네이버 목록 가져오기 V50의 intent·retention·권한은 이 Work가 소유하거나 선행 조건으로 요구하지 않는다. Caption/Body/Visible Text의 수집·coverage·locator·provenance와 policy threshold는 변경하지 않는다. 불완전/실패/확인 필요를 자동 저장으로 승격하지 않고 기존 SourceProjection의 품질 신호를 잃기 전에 eligibility로 동결한다. Named 단일 후보라는 이유만으로 수집 권리나 coverage 검증을 생략하지 않는다.

## Implementation Plan

- Expected modules/files: W1은 extractionjob·새 extractioncompletion·savedplacecard neutral core/Worker composition·placeresolution의 durable projection·runtime/schema tests, Shared extraction-job strict contracts, V49와 migration/provision/packaging·exact Harness/GoCD/CI consumers 및 rollout runbook을 소유한다. W2는 Native host/Swift share journal·device registration·notification/queue/inbox/map banner·App composition과 회귀 및 current-state를 소유한다. exact 허용 경로는 두 Planned Work에 고정한다.
- Sequence: 사용자 요약 승인 → source 없는 Approved 정정 spec/Planned Work PR 및 develop 선병합 → V49 번호 연결 준비 → 사진 복구 V48 선행 Work 실제 병합·comparison base 고정 → W1 서버/Shared/호환 schema 구현·검증·독립 verifier/reviewer → W2 Native 연결·검증·독립 verifier/reviewer → 두 Work 실제 병합을 포함한 clean E의 통합 검증 → source-free Reviewed closure. 승인 전 PR/구현을 시작하지 않는다. 정정 spec 선병합 후 기존 미병합 구현의 V49 번호·경로 연결을 준비한다. W1 최종 구현 통합·검증·merge는 사진 복구 V48 Work(#2300)의 실제 develop 병합 이후 그 source가 포함된 comparison base에서 수행한다. V48의 SQL/history/checksum·사진 실행 정책 pin과 기존 Job/receipt 데이터·CHECK/ACL을 그대로 보존하고 충돌하는 공통 provisioner/readiness/package/selector는 양쪽 실제 계약을 함께 만족하게 연결한다. 선행 source를 임의 cherry-pick하거나 V48 없이 검증을 통과한 것으로 기록하지 않는다. V48 기준이 확정되기 전의 검사는 V49 통합 Pass가 아니다. 준비 승인: 사용자의 추가 지시에 따라 V48 미병합 기간에도 별도 미병합 브랜치에 W1과 W2 구현을 준비할 수 있다. W2는 준비 중인 W1의 additive Shared 계약 위에 stack하되 실제 Work PR은 W1 병합 뒤 시작한다. V49 SQL의 사전 거절 guard를 유지하고 준비 검사를 V48→V49 통합 Pass나 Implemented evidence로 기록하지 않는다.
- Contract impact: 기존 READY의 의미를 바꾸지 않고 completion 별도 축·versioned opt-in wire·자동 저장 receipt를 추가한다. 서버 선배포만으로 구앱의 수동 접수가 자동 저장으로 바뀌지 않는다. 새 앱의 모든 신규 공유는 HYBRID이며 사용자 설정 토글은 없다.
- Verification approach: eligibility matrix, disposable DB의 atomic commit/replay/concurrency/rollback과 upgrade, loopback push, legacy/new strict wire·Native production request/controller/component 연결을 검증한다. 스토어/실기기/실제 provider 성공은 별도로 확인한다.
- Risks and rollback: candidateCount 기반 오판·commit 전 성공 알림·중복 보상·역순 잠금·구앱 strict parser·pending journal mode 변경·최신 saved 알림에 가려진 배너를 주요 위험으로 다룬다. rollback은 신규 hybrid 접수를 기존 admission 제어로 닫고 compatible reader/Worker로 accepted Job을 drain/expire한다. 새 별도 flag를 추가하지 않는다. V49/receipt/저장 카드를 남기고 DB down/reset/과거 binary의 무조건 복귀를 하지 않는다. 배포 인계는 compatible server+V49 → 준비 확인 → Native 업데이트 순서이며 app 자동업데이트 여부에 의존하지 않는다.

## Work Items

- `implement-server-auto-save`
- `connect-native-hybrid-completion`

## Acceptance Criteria

- [x] AC1: 전체 READY/각1개 1·N행/중복행은 eligibility 기준과 일치하고 partial·0개·복수·주소형·context 실패·충돌·limit/rights 문제는 글 전체 자동 저장0으로 구별한다. 현재 requiresSelection=true여도 안전한 SINGLE은 지원한다.
- [x] AC2: 새/구 client·mode/header·parent retry·pending journal·strict wrapper·no-header 호환과 idempotency conflict를 검증한다. 과거 Job auto-save/backfill0, Web/legacy profile 변화0이다.
- [x] AC3: disposable DB에서 completion→save→receipt→notification/outbox가 원자적이다. lost fence·unknown commit·duplicate/redelivery·동시 manual·삭제 후 receipt 재관측에서 카드/source/보상/후속 예약/푸시 중복 및 재생성0이다.
- [x] AC4: source 정보 선택/identity conflict·definite save 실패는 전체 저장을 롤백하고 기존 수동 복구로 연결된다. withdrawal/epoch/retention/expiry는 새 저장/성공 알림0이고 일반 조회 오류를 빈 결과로 바꾸지 않는다.
- [x] AC5: saved/기존 재확인/수동 필요 푸시의 copy·schema·capability/generation·privacy·retry가 정확하다. APNs 권한/유실과 무관하게 저장/inbox가 성립하고 legacy parser에 새 payload를 보내지 않는다.
- [x] AC6: 기존 알림 디자인에서 saved N곳·이미 저장 N곳과 선택 action 제거가 정확하다. cold/warm/late-push/login/owner전환에서 READY·PARTIAL 완료 tap은 일반 앱 진입만 하고 알림함/후보 화면 자동 이동·result/save 호출·tap 자체의 읽음 ACK는0이다. cold 기본 홈·warm 현재 화면 보존과 partial 미읽음 배너 유지, 명시적 배너/알림 action의 후보/직접 찾기 이동 및 실제 표시 revision만 읽음 처리를 검증한다.
- [x] AC7: 홈 배너는 unread actionable만 표시하고 partial/복수/후보 없음 각각 올바른 문구·화면을 제공한다. 새 saved 항목/페이지 경계가 older actionable을 가리지 않고 overlay·검색/카드 층위·접근성 계약을 유지한다.
- [x] AC8: 서버 저장 후 홈·보관함·최근 장소·marker가 재조회로 반영되고 재관측·foreground·오류 재시도에서 중복 저장/analytics가 없다. 기존 수동 선택·직접 검색 저장·검색 취소/복귀가 정상이다.
- [x] AC9: V1–V49 fresh/V48→V49 upgrade/repeat/rollback/negative readiness·ACL·V1–V48 기존 row/checksum·runtime isolation과 실제 dev/prod package·finite Harness/GoCD/CI 소비자를 검증한다. 새 provider/credential/role/pool 및 공개 저장 bypass0이다.
- [x] AC10: 실제 production adapter를 사용하는 합성 end-to-end가 새 share→완료→서버 저장→push 일반 앱 진입→홈 목록 및 명시적 inbox/banner 확인·manual fallback을 연결한다. server-first·구/신 앱 혼재·rollback/drain 인계가 있고 Work와 fixed-E 검증 및 source-free closure를 구별한다.

## Verification Plan

Validation contract: spec-impact-v1

| Phase | Work ID | Targets |
| --- | --- | --- |
| work | implement-server-auto-save | none |
| work | connect-native-hybrid-completion | none |
| closure | N/A | none |

- 추가 target none은 actual backend/infra/shared/native·forced consumer·policy 하한을 줄이지 않는다. 각 Work final은 `pnpm run harness:check`, 독립 verifier/reviewer는 exact V/current candidate의 실제 근거를 확인한다. evidence 뒤 source 변경 시 미병합 evidence chain을 재구성한다.
- W1 feature integration: disposable PostgreSQL의 실제 admission/Worker completion/common save core/receipt·notifications/push store→loopback APNs, API legacy/new wire와 Shared fixture를 연결한다. rollback·commit 후 응답 유실·manual 경쟁·owner/epoch/rights/device revoke·consumer redelivery·중복 장소·설명 CHOOSE를 포함한다. provider 호출은 fake/loopback으로 고정하고 추가 추출0을 assert한다.
- V49 전용 `bash infra/postgresql/tests/extraction-auto-save-v49.sh`는 실제 병합된 V48을 포함한 fresh V1–V49/populated V48→V49/repeat/transaction rollback·history/unique/CHECK/FK/ACL·사진 복구 V48의 NULL/v1/v2 실행 pin·Job/receipt 및 기존 extraction Job/device rows·negative readiness를 검증한다. 실제 migration 소비자는 registered `migrator`, `runtime-tools`, `static`, `gocd-control` recipe와 현재 필요한 Harness mapping 회귀로 실행한다. 별도 소비자가 요구하는 production migrator smoke·local guard·parity 검사를 생략하지 않는다.
- W2 feature integration: 기존 production requester/queue/notification handlers를 fake authenticated transport와 합성 iOS/Android component에 연결한다. Swift share의 frozen mode/header/journal replay와 receipt strict parser를 기존 Swift/Node contract harness로 검증한다. READY·PARTIAL push tap은 내부 화면 자동 이동/result/save/읽음 ACK0, actionable 배너는 명시 tap 뒤 fresh 후보 페이지/직접 찾기, page-limit+older unread, owner/foreground/unknown-save 보호 및 목록 refresh를 검증한다.
- iOS cold/warm/foreground와 Android host share/routing/accessibility를 합성 검증한다. 실기기 APNs·실제 provider·스크린리더 음성·OS 공유 sheet/로그인·TestFlight는 이 source gate의 성공으로 표현하지 않는다. 후속 실제 배포 수용 항목으로 runbook에 남긴다.
- Closure는 trusted Work merge를 포함한 clean fixed E에서 실제 선택된 baseline·AC1–10의 통합을 수행하고 verifier/reviewer가 aggregate를 확인한다. final `harness:check`는 source-free 완료 문서 gate다. DB/Swift 필수 검사를 실행하지 못하거나 skip하면 해당 항목은 Pass가 아니다.

## Verification Results

Result: Pass
Base ref: 9b98d4fe437b2ebd817763f96449c7a8e5bee231

- Command: Approved ref `5a4f39df364b9fc95f333ed82559ae42e2e8389a`, W1 실제 merge `07930407dc22637c613548250b8b2ff294e929d6`(#2313), W2 실제 merge `9b98d4fe437b2ebd817763f96449c7a8e5bee231`(#2314)를 확인했습니다. 사진 복구 V48 `df636772770c5f220d3712fd088ae434fa378e9c`(#2300)을 포함하는 clean E를 고정했습니다. 승인 scope의 실제 W1 94경로/W2 46경로, 중복 제거 138경로와 preparation control 23개를 결속했습니다.
  - Result: Pass
- Command: E preparation이 반환한 literal 명령 19개와 별도 명시 통합 검사를 같은 source/control/lockfile에서 실행했습니다. 명령 전후 preparation identity를 확인하며 application의 private root 제거와 force를 유지했습니다. 19개 모두 exit0이며 성공 명령 시간 합계 731.948초입니다. 실제 argv·exit·시간·원시 로그는 `/private/tmp/pinpop-auto-save-v49-closure-9b98/result.json`과 연결 로그에 남겼습니다.
  - Result: Pass
- Command: quick7.727초·전체 document222.343초·parity2.33초·frozen install1회0.743초가 통과했습니다. Infra의 `gocd-control`13.668초·`migrator`297.574초·`runtime-tools`57.443초·`static`33.039초도 모두 exit0입니다.
  - Result: Pass
- Command: 등록 정책 fixture는 실제 실행 0그룹·재사용 12그룹입니다. 원래 command·Pass·시각·시간을 recipe 로그에 보존했습니다. direct-node outer wrapper의 pnpm 실행 환경 차이를 진단해 소유 프로세스만 SIGTERM143으로 종료하고 동일 E/literal 명령을 정상 pnpm run 환경에서 재개했습니다. 최초 중단643.49초는 별도 실패/중단 attempt로 남겼으며 source·preparation·cache/store를 수정하거나 중단을 Pass로 바꾸지 않았습니다.
  - Result: Pass
- Command: Shared 타입·export22·1,858건, Web/Native 강제 타입 검사(cache0), Web build(cache0)·1,181건과 Native4,654건을 실제 실행했습니다. Web lint literal은 정상 Turbo cache hit1/1이고 Native14건은 기존 무관한 보강 opt-in skip입니다. 본 기능의 필수 통합·DB·Swift 검사는 skip0입니다.
  - Result: Pass
- Command: `pnpm run be:check`는 exit0/15.216초이며 Java test는 정상 Gradle UP-TO-DATE, Node71건·사진 client3건은 실제 실행입니다. W1의 전체 Java6,864건을 E의 신규 실행으로 계산하지 않습니다.
  - Result: Pass
- Command: 기존 `bash scripts/extraction-jobs/verify.sh`를 E에서 실행해 exit0/465.23초, 실제 Backend108 suites/698건과 Shared·Native733건을 확인했습니다. network-deny·ACL·auth/proof/replay/runtime isolation을 포함합니다. 이어 runbook의 fresh producer→App 명령을 그대로 실행해 exit0/65.46초, Backend25건·Shared/Native/App393건을 확인했습니다. 필수 JSON2개를 새로 만들고 존재 검사와 명시적 fixture 환경변수를 적용했습니다.
  - Result: Pass
- Command: 추가 network-deny Gradle rerun에서 `NaverAutomaticEligibilityTest`4건과 `NaverSourceBatchIntegrationTest`19건, 합계23건을 E에서 새로 실행했습니다(exit0/75.33초, skip/fail/error0).
  - Result: Pass
- Command: production Swift5파일과 기존 테스트3파일을 임시 패키지에 복사해 XCTest39건을 실행했습니다(exit0/16.64초). Node loopback/plugin5건은 exit0/0.17초입니다. loopback 자원은 정리했습니다. 실제 OS/APNs/서명 성공으로 확대하지 않습니다.
  - Result: Pass
- Command: E의 V49 전용 fresh/V48→V49/repeat/rollback·history/catalog/immutable/FK/CHECK/unique/최소ACL은17.51초에 통과했습니다. 별도 production TLS migrator131.22초, local guard201.07초, production source checker0.06초, GoCD parity59건15.33초도 exit0입니다. V1–V48 checksum·사진 복구 NULL/v1/v2 pin·기존 row 보존을 확인했습니다.
  - Result: Pass
- Command: Work의 final `harness:check`와 local-compose CI23단계 성공을 각 exact candidate에 결속해 보존했습니다. W1 final Harness813.12초/Compose1,045.94초, W2 final Harness45.66초 및 source Compose805.36초입니다. E의 실제 aggregate 검사와 뒤따르는 source-free 완료 문서 gate를 이 Work 결과로 대신하지 않습니다. 원격 GoCD 미통과를 허용한 사용자의 지시는 로컬 검사 생략 권위가 아닙니다.
  - Result: Pass
- Command: 실제 DB 저장→delivery→loopback push와 합성 Job/Completion→production HTTP serializer의 두 생산자를 strict Shared·Native production requester/queue/App·목록 controller로 연결했습니다. 승인된 합성 통합이며 동일 DB Job을 HTTP로 재조회한 단일 live end-to-end 또는 실제 provider/APNs 성공은 아닙니다.
  - Result: Pass
- Command: 독립 verifier `pinpop-verifier.verify_share_auto_save_server`가 `2026-11-09T11:41:12Z`에 전체 AC1–10과 실제 로그를 대조해 Pass를 반환하고 마지막 `assertPreparationIdentity`를 별도 실행해 통과했습니다. 열린 blocking finding은 없습니다. 최종 reviewer 판정과 완료 문서 gate는 별도 단계입니다.
  - Result: Pass

## Verification Review

Verdict: Pass

- AC1: Pass - E의 eligibility4건·자동 저장 DB20건에서 전체 READY와 각 행의 안전한 단일 후보, 중복 장소 및 partial/빈 결과/복수/identity·rights·limit 경계를 확인했습니다. 일부 결과만 자동 저장하지 않습니다.
- AC2: Pass - MANUAL/HYBRID admission·mode conflict·parent retry·legacy wire와 신규 strict wrapper, Swift/host/device journal의 원래 mode/body/key/generation replay 및 과거 Job backfill0을 확인했습니다.
- AC3: Pass - 실제 DB completion/common save core/receipt/outbox의 원자성, 중복 공유·manual 경쟁·재시도·응답 유실 재조회·삭제 후 replay를 검증했습니다. 중복 카드·보상·후속 예약과 추가 provider 실행을 방지합니다.
- AC4: Pass - 설명 CHOOSE·identity/revision 충돌과 저장 실패는 전체 자동 저장 영역을 롤백하고 수동 복구로 연결됩니다. withdrawal/epoch/retention/fence와 결과 불명·조회 오류를 성공 또는 빈 결과로 바꾸지 않습니다.
- AC5: Pass - 실제 DB→delivery→loopback의 저장/기존 재확인 문구, strict payload·capability/generation·권한 철회·APNs 재시도 경계를 확인했습니다. legacy device에 새 payload를 보내지 않으며 푸시와 저장 성공을 구분합니다.
- AC6: Pass - cold/warm·auth/owner/foreground·늦은/중복 READY/PARTIAL push의 일반 앱 진입과 갱신, 자동 내부 화면 이동/result/save/tap ACK0, saved count·선택 CTA 제거 및 명시 확인 뒤 표시 revision ACK를 검증했습니다.
- AC7: Pass - unread actionable 배너, saved/processing/만료 제외, 50개 밖 older summary, 후보 없음 직접 찾기·read/dismiss·검색/overlay 숨김을 확인했습니다. 합성 iOS/Android·320px·글자 배율1/2·최소44dp·접근성 문구 검사가 통과했습니다.
- AC8: Pass - 서버 저장 관측과 foreground의 보관함/홈/최근 장소/marker 재조회, receipt 중복·유실 응답 복구, client save/analytics0 및 기존 수동 선택·직접 검색 저장·취소/복귀를 확인했습니다.
- AC9: Pass - 실제 V48 위의 V49 fresh/upgrade/repeat/rollback, history/checksum·사진 pin/Job/receipt·기존 행·CHECK/FK/unique/ACL을 검증했습니다. runtime isolation 및 migrator/runtime-tools/static/gocd-control·production/local/parity가 통과했습니다.
- AC10: Pass - E에서 production adapter를 연결한 서버·Shared·Native 합성 통합을 실행했습니다. server-first·혼재·rollback/drain 인계, Work와 fixed-E aggregate 및 source-free 완료 문서 gate, 실제 배포 수용 범위를 구분했습니다.

## Open Decisions

Blocking decisions: No

- “단일 후보”는 글 전체가 장소 하나라는 뜻이 아니라 모든 장소 행에 확정 후보가 하나씩 있다는 의미로 고정한다. 전체 준비가 안 되면 일부만 자동 저장하지 않는다.
- 2026-11-06 사용자 정정: READY·PARTIAL 완료 푸시는 앱만 실행/복귀시키고 알림함으로 라우팅하지 않는다. cold 기본 홈·warm 현재 안전한 화면을 유지한다. 후보 선택은 명시적인 홈 배너/알림함 action에서 시작한다. 기존 알림 컴포넌트와 unread 배너 조건은 유지한다.
- 복수 후보도 선택 필요 배너 대상이다. 만료/보안 실패와 일반 후보 없음은 구별한다. 배너는 기존 요청의 unread 조건을 유지한다.
- 최초 제품 승인과 Work2개는 유지한다. 이번 정정 범위는 사용자 지시의 V48 사진 복구 → V49 공유 자동 저장 → V50 네이버 목록 순서 중 잘못 기록된 자동 저장 predecessor의 정정이며, 승인 후 artifact-only spec 선병합과 실제 V48 source 병합을 구별한다. 운영 적용·배포 승인은 포함하지 않는다.
