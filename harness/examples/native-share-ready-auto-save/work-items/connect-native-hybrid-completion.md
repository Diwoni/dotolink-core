# Work Item: Native 공유·저장 알림·선택 필요 홈 배너 연결

Status: Merged
Feature slug: `native-share-ready-auto-save`
Work ID: `connect-native-hybrid-completion`
Approved spec ref: 5a4f39df364b9fc95f333ed82559ae42e2e8389a
Surfaces: native, repository
Path scope: frontend/apps/native/App.tsx, frontend/apps/native/src/app/, frontend/apps/native/src/features/extraction-jobs/, frontend/apps/native/src/features/notifications/, frontend/apps/native/src/features/share-intent/, frontend/apps/native/src/features/auth/auth-app-composition.component.test.tsx, frontend/apps/native/src/features/auth/auth-runtime.ts, frontend/apps/native/src/features/auth/auth-runtime.test.ts, frontend/apps/native/src/features/place-candidate-selection/, frontend/apps/native/src/features/product-analytics/, frontend/apps/native/src/features/map/index.ts, frontend/apps/native/src/features/map/map-search-view.tsx, frontend/apps/native/src/features/map/map-validation-screen.tsx, frontend/apps/native/src/features/map/map-home-screen.test.ts, frontend/apps/native/src/features/map/map-home-renderer-loading.component.test.tsx, frontend/apps/native/src/features/map/map-home-notifications.component.test.tsx, frontend/apps/native/assets/map-home-ui/selection-chevron.svg, frontend/apps/native/src/features/archive/, frontend/apps/native/src/features/saved-place-map-preview/, frontend/apps/native/ios-share-extension/, frontend/apps/native/modules/pinpop-share-ingestion/index.ts, frontend/apps/native/modules/pinpop-share-ingestion/ios/PinPopShareIngestionModule.swift, frontend/apps/native/modules/pinpop-share-ingestion/ios/PinPopMutationContract.swift, frontend/apps/native/modules/pinpop-share-ingestion/ios/PinPopMutationJournalStore.swift, frontend/apps/native/ios-uitests/SwiftPackage/Tests/PinPopShareExtensionContractTests/, frontend/apps/native/plugins/withPinPopShareIngestion.cjs, frontend/apps/native/plugins/withPinPopShareIngestion.test.cjs, scripts/extraction-jobs/verify.sh, scripts/extraction-jobs/ios-loopback-server.cjs, scripts/extraction-jobs/ios-loopback-server.test.cjs, docs/architecture/current-state.md, docs/runbooks/native-share-ready-auto-save.md
Acceptance criteria: AC2, AC5, AC6, AC7, AC8, AC10
Depends on: implement-server-auto-save
Owner: main-agent
Merged ref: 9b98d4fe437b2ebd817763f96449c7a8e5bee231
Verification base ref: 07930407dc22637c613548250b8b2ff294e929d6
Verification result: Pass
Verified by: pinpop-verifier.verify_share_auto_save_server
Verified at: 2026-11-09T11:11:14Z
Review result: Pass
Reviewed by: pinpop-reviewer.review_auto_save_preparation
Reviewed at: 2026-11-09T11:13:03Z

## Scope

- 2026-11-09 사용자는 `auth-runtime.test.ts`의 기존 테스트 1개를 새 응답 버전 v3와 hybrid 헤더 확인에 맞추는 경로 추가를 “테스트 파일 추가 승인”으로 명시 승인했다. 제품·로그인 정책은 변경하지 않는다.

- 2026-11-09 사용자는 `auth-runtime.ts`의 새 completion 응답 타입 연결을 위한 경로 추가를 “파일 추가 승인”으로 명시 승인했다. 기존 인증 요청에 새 타입과 frozen completion mode만 전달하며 로그인·토큰·권한 정책은 바꾸지 않는다.

- 기존 host/iOS extension의 신규 NAVER 공유·비동기 접수에 hybrid 계약을 연결한다. historical pending request와 mutation journal은 원래 body/key/header를 replay하고 mode를 바꾸지 않는다. Android는 기존 host 공유 진입을 사용한다.
- device hybrid capability와 strict v1/v2 push, 새 metadata/result/summary reader를 연결한다. authentication/owner/profile/epoch/foreground 및 in-flight/unknown-save 경계를 유지한다.
- READY·PARTIAL 완료 푸시 tap은 fresh completion 확인 후 일반 앱 진입만 수행한다. cold는 기존 gate 뒤 기본 홈, warm은 현재 안전한 화면/입력을 유지하고 알림함/후보 페이지 자동 이동과 읽음 ACK는 없다. 사용자가 홈 배너/알림함 action을 눌렀을 때만 후보/직접 찾기로 라우팅한다. 저장 N곳/기존 재확인 문구와 선택 버튼 제거는 기존 알림 디자인에서 유지한다.
- PR2296의 미병합 배너 UI를 필요한 범위에서 현재 base에 반영하고 unread actionable만 표시하도록 한다. 신규 saved 알림에 가려진 older actionable도 summary highlight로 보여준다. partial/복수는 후보 선택, 후보 없음은 정확한 직접 찾기 문구/복구다.
- 서버 저장 관측/foreground 뒤 기존 보관함·최근 장소·지도 조회를 갱신한다. archive/map-preview 범위는 이 refresh 연결/회귀만, product-analytics 범위는 자동 완료 재관측으로 수동 save 이벤트를 중복 발생시키지 않는 연결/회귀만 허용한다.
- Native root는 feature public entry 조합, 기능 로직은 해당 feature에 둔다. iOS plugin은 기존 generated share wiring/contract regression만 허용하며 신규 flag·키·의존성·bundle/signing/version 변경은 없다.
- 이 Work의 실제 앱 구현만 current-state/runbook에 추가하고 실제 TestFlight/OS push/provider 성공은 기록하지 않는다.

## Merge Safety

- 별도 미병합 브랜치의 준비 구현은 허용하며, 최종 rebase·검증·Work PR은 서버 Work가 develop에 Implemented로 병합된 comparison base에서 진행한다. 새 Shared 계약 소비와 동일 feature의 두 번째 Work만 변경하며 spec·첫 Work evidence를 수정하지 않는다.
- W1 서버·V49 준비 확인이 앱 배포 전제다. 새 클라이언트가 구서버 오류를 받으면 기존 안전한 오류/재시도 UX를 사용하며 무header 재전송·자동 manual downgrade·로컬 저장 성공 표시는 없다.
- 이전 TestFlight branch 전체를 무조건 cherry-pick하지 않는다. 이미 병합된 search card overlay/save-only 동작과 최신 develop의 다른 UI를 유지하고 필요한 배너만 통합한다. PR2296이 먼저 병합되면 같은 UI를 중복 추가하지 않고 현재 base의 구현을 새 조건에 연결한다.
- 저장/후보 선택/검색 중인 화면을 arrival나 배너 refresh가 가로채지 않는다. owner 전환의 늦은 saved 응답은 새 owner 목록이나 read ACK를 만들지 않는다.
- 완료 뒤 fixed clean E에서 서버와 이 Work의 통합 AC를 확인하고 source-free closure한다.

## Verification Plan

- spec-impact-v1 row와 actual Native/Swift/plugin/source 하한을 합치고 final `pnpm run harness:check`를 수행한다. exact V/current candidate에 verifier/reviewer evidence를 결속한다.
- AC2/AC5: production host/device requester와 Swift ShareContract/ShareClient/vault·mutation journal의 신규 mode, historical absent mode, replay conflict·owner/epoch/generation·구/신 push strict parsing을 검증한다. 기존 Swift package와 Node loopback harness를 사용하고 필수 Swift 실행을 skip한 채 완료로 처리하지 않는다.
- AC6: cold/warm·인증 지연·owner 전환·중복 tap·늦은 processing push·foreground arrival를 실제 queue/router/component로 연결한다. READY·PARTIAL은 알림함/후보 화면 자동 이동·result/save 호출·tap 자체의 읽음 ACK0, cold 기본 홈·warm 현재 화면 보존 및 offline/느린 resolver가 앱 진입을 막지 않음을 확인한다. partial의 unread 배너 유지와 명시적 배너/알림함 action 뒤에만 후보 이동·표시 revision ACK, 정확한 count/copy·saved CTA 부재를 함께 검사한다.
- AC7: partial/multiple/no-candidate/legacy-manual·저장실패/만료와 read/dismiss, >50개 페이지 및 최신 saved/older actionable, 검색/preview/detail 가림·취소·복귀·글자 확대/접근성 label을 합성 iOS/Android에서 검증한다.
- AC8/AC10: 서버 fixture completion→shared parser→Native production queue/notification→일반 앱 진입→명시적 inbox/banner 확인·library/map invalidation 통합을 실행한다. 새 저장 표시, unknown response 재조회, 반복 foreground/receipt의 중복 save·analytics0 및 기존 직접 검색 저장을 확인한다.
- 실제 iPhone/Android OS share·APNs 표시·외부 로그인/provider·TestFlight 업로드는 후속 배포 수용으로 구별하고 합성 결과로 성공을 주장하지 않는다. 모든 실제 command/exit/count/duration과 미확인 범위를 기록한다. evidence 뒤 source 변경 시 미병합 evidence chain을 재구성한다.

## Verification Results

Result: Pass

- Source candidate `b029a57df94f09ed472e03c62aac5a1eb2961fa8`의 46개 변경 경로를 exact V `07930407dc22637c613548250b8b2ff294e929d6` 및 Approved spec ref `5a4f39df364b9fc95f333ed82559ae42e2e8389a`에 결속했습니다. 실제 W1 서버 Work 병합을 포함하며 spec·W1·W2 static contract는 불변입니다. 최신 develop의 보관함 UI도 유지했습니다.
- Command: `pnpm run harness:check`
  - Result: Pass, exit 0, `work-candidate/full`, 3,053.54초. 정책 2그룹 744건을 실제 실행했습니다(spec-selection 3건/726.078초, dispatcher 741건/2,262.677초, 재사용 0). frozen install 1회와 Native 타입 검사 1회(cache 0), Native 전체 306파일/4,654건(21.02초)이 통과했습니다. 현재 후보의 lifecycle/content/secret/document/parity, 선택된 정책 검사와 Native 실제 하한을 수행했습니다. 최종 verifier·reviewer 기록 후 candidate에서 이 gate를 다시 실행합니다.
- Command: `bash scripts/extraction-jobs/verify.sh`
  - Result: Pass, exit 0, 443.87초. 기존 스크립트를 그대로 실행했습니다. Backend 108 suites/698건과 Shared·Native 54파일/733건이 통과했고 필수 검사의 failure/error/skip은 0입니다. PostgreSQL ACL·기존 auth/proof/replay/runtime isolation과 Shared/Native 타입·Swift 구문 검사도 포함합니다.
- Command: runbook에 고정한 fresh Backend producer→strict Shared·Native·App 보완 명령
  - Result: Pass, exit 0, 64.79초. 이전 fixture 두 파일을 제거한 뒤 automatic-save DB 20건과 production wire 5건을 실제 실행했습니다(2 suites/25건, skip 0). 두 JSON의 존재를 필수 확인하고 명시적 fixture 환경변수로 Shared·Native·실제 App 통합 28파일/393건을 실행했습니다(2.58초). 독립 verifier도 같은 clean 후보에서 completion 9건·App 23건, 합계 32건을 2.14초에 실행해 통과했습니다.
  - push JSON은 실제 disposable DB 자동 저장→delivery→loopback 결과입니다. Job JSON은 합성 Job/Completion 입력을 production HTTP serializer에 전달한 wire입니다. 두 생산자와 Native 소비자를 연결한 승인된 합성 통합이며, 동일 DB Job을 HTTP로 재조회한 단일 실서비스 end-to-end라고 주장하지 않습니다.
- Command: production Swift source를 복사한 기존 Swift package의 `swift test` 및 Node loopback/plugin 회귀
  - Result: Pass. production ShareContract/ShareClient/ShareVault·mutation contract/store와 테스트를 임시 패키지로 옮겨 XCTest 39건을 실행했습니다(전체 명령 16.44초, failure/skip 0). 독립 verifier가 manifest의 8개 Swift 파일 hash 및 production 5파일의 byte equality를 확인했습니다. Node 5건은 exit 0, 0.17초입니다. loopback 프로세스는 정리했습니다.
- 현재 후보 Native 전체 검사에서 기존 별도 보강 통합 opt-in 14건만 skip입니다. 자동 저장·배너·푸시 및 필수 DB·Swift 검사에는 skip이 없습니다.
- Command: 현재 PostgreSQL canonical 23단계를 그대로 실행한 local-compose CI
  - Result: Pass, source candidate에서 23단계 모두 exit 0, 805.36초. script/workflow hash, V49 및 기존 upgrade·ACL 회귀, API·Worker 기동과 일회용 자원 정리를 확인했습니다. 이후 evidence 문서만 변경하고 application/CI 입력의 byte equality를 보존하며 최종 HEAD의 Harness는 새로 실행합니다. 원격 GoCD 실패에 대한 사용자 예외는 이 로컬 검사를 대체하지 않습니다.
- AC2/AC5: Pass. 신규 NAVER hybrid 요청·device capability, historical pending/Swift journal의 원래 body/key/header와 generation replay, strict 구·신 push/완료 응답을 확인했습니다. 무header fallback·기존 요청의 mode 변경은 없습니다.
- AC6: Pass. 기존 알림 컴포넌트의 저장 N곳·기존 저장 확인 문구와 선택 CTA 제거, iOS cold/Android warm·auth/owner/epoch/foreground·중복/늦은 tap에서 일반 앱 진입을 확인했습니다. 푸시 자체의 inbox/result/selection 이동·result/save 호출·읽음 ACK는 0이며 warm 화면/입력을 유지합니다. 명시적 배너/알림 action 뒤에만 후보/직접 찾기로 이동하고 실제 표시 revision을 읽음 처리합니다.
- AC7: Pass. partial/복수/no-candidate/legacy manual 및 읽음·만료·저장실패 구분, 최신 50개 밖의 older actionable summary, 검색/preview/detail 가림·복귀와 stale callback 보호를 확인했습니다. 새 배너의 iOS/Android NativeWind·320px·글자 배율 1/2에서 production Text의 확대 허용·line cap/고정 높이 부재·flex copy·44dp 이상 target·role/label/hint·decorative icon·press/route를 검증했습니다. 독립 component 34/34건, 0skip, 1.96초입니다. 실제 glyph 배치·VoiceOver/TalkBack 음성 확인은 포함하지 않습니다.
- AC8/AC10: Pass, W2 범위. production requester/notification handler/queue/App와 기존 archive controller·map session을 연결해 receipt 단위 갱신, 응답 유실 후 foreground 재조회, 반복 관측의 client save·수동 저장 analytics 0, 기존 직접 검색 저장을 확인했습니다. 서버 선반영·구/신 앱 혼재·재시도·복귀 인계를 runbook에 기록했습니다.
- 실패·준비 결과는 구분했습니다. 8111 Harness는 기존 검증 스크립트의 미등록 consumer 때문에 즉시 실패했고 upstream 원문 보존+별도 실제 명령으로 정리했습니다. 6ace의 보완 검사에서는 Job producer 누락을 mandatory fixture guard가 거절했으며 현재 후보에서 실제 두 생산자를 모두 실행해 해결했습니다. 취소된 7bad Harness나 준비 단계 성공을 현재 Pass로 옮기지 않았습니다.
- 열린 verifier blocker는 없습니다. 이 결과는 W2 source 검증이며 최종 evidence 기록 후 PR gate, 실제 두 Work merge를 포함하는 fixed-E aggregate 검증과 source-free closure는 별도 단계입니다. 운영 DB/AWS/provider/APNs·실기기 OS 공유·TestFlight 실행은 포함하지 않습니다.

## Review Results

Result: Pass

- Exact Approved ref `5a4f39df364b9fc95f333ed82559ae42e2e8389a`, comparison base V `07930407dc22637c613548250b8b2ff294e929d6`, source `b029a57df94f09ed472e03c62aac5a1eb2961fa8` 및 initial verifier commit `670a06271e08d1334bd894a5c667529b5d7085ca`를 독립 검토했습니다. source 46경로 모두 승인 범위 안이며 실제 W1 병합과 dependency 순서가 맞습니다. Spec·W1·W2 static contract는 불변이고 초기 전이는 허용 verifier 필드·결과만 변경했습니다.
- 신규 hybrid 요청과 historical frozen journal의 호환, READY/PARTIAL 일반 앱 진입, owner/epoch/foreground fence, receipt 중복 방지와 목록 갱신, older summary 항목의 실제 표시 revision ACK를 확인했습니다. 통합 검사 공백과 읽음 경쟁 조건은 해결됐으며 AC2/AC5/AC6/AC7/AC8/AC10의 W2 범위에 열린 blocker가 없습니다.
- 같은 source/base의 실제 Harness exit 0·Native 4,654건, Compose 23단계, Backend fixture 생산과 Shared/Native/App·Swift·Node 결과를 대조했습니다. 기존 무관한 opt-in skip 14건과 합성 Job serializer/실제 DB push의 생산자 경계를 정확히 구별했습니다. 배너의 합성 접근성/스타일 검사는 실제 화면 glyph·OS 음성 확인으로 확대하지 않습니다.
- 최종 변경이 이 evidence 문서뿐이면 Compose 성공은 위 source에 결속해 유지하고 최종 HEAD에서 Harness를 새로 실행합니다. source가 바뀌면 이 evidence chain을 재구성해야 합니다. 이 판정은 fixed-E aggregate closure, 운영 DB/AWS/provider/APNs·실기기/TestFlight 실행을 포함하지 않습니다. 리뷰 중 tracked 수정이나 중복 heavy test는 수행하지 않았습니다.
