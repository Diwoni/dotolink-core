# Spec: Native 공유 자격 세대 고착 제거·복구와 공유 확장 거절 원인 안내

Status: Approved
Change class: contract

Approval: Approved
Approved by: diwoni
Approved at: 2026-11-23T04:32:27Z
Approval reference: 2026-11-23 사용자 대화에서 독립 verifier가 Work 후보를 Fail로 판정했다는 보고를 받았다. 사유 중 하나는 실기기·simulator·폭 실측·문구 검수·렌더 확인이 Work 단계 검사로 지정돼 있다는 것이었다. 사용자는 "수동 QA는 머지 후에 할게"라고 말한 뒤 "재승인: 수동 검사를 Closure로"를 선택해, 수동 검사를 Closure E 단계로 옮기는 재승인을 명시적으로 승인했다. 요구사항 R1–R15와 AC 내용은 바꾸지 않는다.

Owner: diwoni
Related issue: 2026-11-22·23 iOS 1.0.4(2477) 사용자 문의 2건(문의 번호 생략) — 인스타그램 공유 시 "공유 설정을 확인해 주세요" 반복
Created at: 2026-11-23T02:36:14Z
Feature slug: `native-share-grant-conflict-recovery`
Surfaces: backend, native, repository
Affected domains: auth-identity, input-sources, ops-observability
Implementation ref: TODO

Execution approval: Not required
Execution approved by: N/A
Execution approved at: N/A
Execution scope: N/A
Execution command: N/A

Review required: verifier+reviewer
Review result: Pending
Reviewed by: TODO
Reviewed at: TODO

## Intent

프로덕션 Prometheus `http_server_requests_seconds_count`를 보면, 두 사용자 문의 직전 구간에 grant 발급 `PUT /api/v1/native-share-ingestion/grants/{installationId}`가 409만 9–11건 반복됐다. 같은 구간의 200과 `POST /api/v3/native-share-ingestions`는 0건이었다. 최근 1주 같은 PUT의 409는 약 64건이다. Loki와 Tempo에는 route·problem code가 남지 않아 서버 데이터로 409 종류를 구분할 수 없다.

Validation-phase material reapproval: 승인 `98d068ee0`의 단일 Planned Work, R1–R15, AC1–AC16의 검증 내용과 Path scope는 유지한다. 바뀌는 것은 수동 검사의 실행 단계뿐이다. 실기기(AC14), 생성 확장의 simulator 상태별 확인(AC4·AC10), 영어 제목 실측과 owner 문구 검수(AC11), 320/402dp·큰 글꼴 렌더(AC12), Swift module 식별자 fail-closed의 기기 확인(AC9)을 Work가 아니라 Work 병합 뒤 Closure E에서 수행·기록한다. Work 단계에서 이 AC들은 자동 검사와 정적 확인으로 판정할 수 있는 부분만 담당하고, 나머지는 Closure의 미완료 항목으로 남긴다. 수동 결과가 실패하면 Closure를 완료하지 않고 후속 Work로 고친다.

Material reapproval: 최초 승인 `f59f099fe`의 단일 Planned Work, R1–R15, AC1–AC16, Non-goals와 계약 영향은 유지한다. Work 후보의 실제 `harness:check`(be:check aggregate)에서 기존 `JdbcExtractionJobRetentionIntegrationTest`의 `expiredGrantSecretNeverResetsTheInstallationHighWater`, `supersededHistoryExpiresButLatestInstallationHighWaterSurvives`가 실패했다. 두 테스트는 R15가 의도적으로 좁게 완화한 "비활성 tombstone만 남은 설치의 expected 0 요청도 conflict"라는 옛 기대를 검사한다. 이 재승인은 그 테스트 파일 하나를 Path scope에 추가해 두 기대를 R15 동작(generation 1 재발급, 이후 정상 rotation)으로 갱신하는 것만 허용한다. 미병합 구현 후보는 승인이나 검증 근거가 아니다.

코드로 확인한 고착 경로는 다음과 같다.

1. 공유 확장 `ShareVault.validGrantUnlocked`는 grant 읽기나 validate가 실패하면 keychain의 grant와 ledger를 삭제한다. validate에는 `expiresAt > now`(만료)도 들어 있다. 이때 installationId, private `grant-registration` 파일, 서버 high-water는 그대로 남는다.
2. 앱 `readGrantMetadata`는 keychain grant가 없으면 nil을 반환한다. 그래서 `expectedGrantGeneration = metadata?.generation ?? 0`이 0이 된다.
3. 서버는 같은 owner+installation의 high-water가 N≥1이므로 `GRANT_GENERATION_CONFLICT` 409를 반환한다. 이 409는 quota를 소비하지 않는다.
4. 앱은 409를 `unavailable`로 처리하고 expected 0 journal을 남긴다. 이후 replay도 서버에 row가 없어 같은 conflict가 나므로 영구 고착된다.

트리거는 다음과 같다.

- Grant 만료 시각은 min(발급+7일, 세션 absolute)이다. 앱은 실행 중이고 만료까지 5분 이내일 때만 갱신한다.
- 세션 idle 만료는 refresh마다 연장된다.
- 따라서 예를 들어 6일차에 앱을 열면 grant가 아직 유효해 갱신하지 않고, 8일차에 인스타그램에서 공유하면 확장이 만료 grant를 삭제해 고착된다.
- 이후 앱을 열어도 회복하지 못한다.
- 로그아웃/재로그인이나 재설치는 새 installationId를 만들어 회복시키지만 약 7일 뒤 재발할 수 있다.
- 서버 Worker는 최신 tombstone을 생성 또는 철회 후 30일이 지나면 삭제한다. 그래서 고착은 마지막 발급 후 최대 약 37일 뒤 저절로 풀린다(코드 추론, 운영 데이터 미확인).

그동안 공유 확장은 grant 없음·지원하지 않는 링크·여러 항목·서버 4xx를 모두 같은 문구로 보여 사용자가 원인을 알 수 없다.

이 spec은 한 Work로 다섯 가지를 전달한다.

- 앱·확장에서 고착 발생원 제거.
- 새 빌드의 bounded 복구.
- 앱 업데이트 전 기존 빌드의 고착 설치를 서버에서 구제하는 좁은 경로.
- 서버 409 problem code 관측과 비밀 없는 로컬 진단.
- 공유 확장의 원인별 안내.

"새로 설치한 직후에도 실패한다"는 제보는 이 경로로 설명되지 않는다. 그래서 첫 로그인 흐름의 겹침은 미확정 후보로 남기고, 합성 회귀와 실기기 manual로 함께 확인한다. 겹침 요인은 KakaoTalk 앱 전환, 알림 권한 alert의 inactive→abort, 튜토리얼에서 인스타그램으로의 이동이고, 이것이 replay·reissue·rebind와 겹치는 경우다.

## Scope

- Backend:
  - grant 발급·철회 결과의 저카디널리티 counter.
  - expected 0 요청에 한해 비활성 tombstone만 남은 설치를 generation 1로 재발급하는 구제 경로(R15).
  - 공개 API·problem body·HTTP status는 바꾸지 않는다.
- Native module(Swift):
  - 마지막 확정 generation 읽기 함수.
  - 알림 선호를 보존하는 공유 설치 reset 함수.
  - 설치 식별자 읽기 실패의 fail-closed.
- Native host:
  - expected 결정에 마지막 확정 generation 사용.
  - 만료 전 선제 갱신 창 확대.
  - 409 분류와 비밀 없는 로컬 진단.
  - 고착 복구 사다리.
  - reset 뒤 알림 재등록과 rebind.
  - 설정 화면 진단 코드.
- 공유 확장(Swift): 만료 grant 보존, 거절 원인별 결과·문구·영어 표기.
- 합성 통합 회귀, PostgreSQL 통합 테스트, Swift contract 검사, 실기기 manual QA, current-state 기록.

## Non-goals

- Grant/device API·DTO·problem code·status·digest(sessionId 포함)·quota(20회/일)·120초 replay 변경.
- R15 밖의 서버 generation fence와 tombstone 의미 변경.
- DB schema/migration, DB 권한 provisioning, Shared 타입, Web, infra/Prometheus/Alloy/Grafana/alert 설정 변경.
- blind generation 증가, 서버 high-water 조회 API 추가.
- 확장에서 앱 열기(openURL/UIApplication), host credential 사용, URL 보관, 지연 자동 접수.
- 이미 접수된 Job의 push binding 소급, 실제 APNs 전달 보장.
- 백엔드 배포, App Store/TestFlight 업로드, 운영 DB 수동 조작, flag 변경.

## Requirements

Paid pilot work items: none

- R1. **Backend 관측.** `NativeExtractionAccessUseCase`의 관측 decorator가 `issueGrant`/`revokeGrant` 결과마다 Micrometer counter `pinpop.extraction.native.grant.mutations`(Prometheus `pinpop_extraction_native_grant_mutations_total`)를 정확히 1회 증가시킨다.
  - Tag는 다음 닫힌 값만 쓴다.
    - `role=api`
    - `operation=issue|revoke`
    - `outcome=issued|relieved|revoked|rejected|error`
    - `reason=none|request_invalid|ingestion_grant_invalid|idempotency_conflict|grant_reissue_required|grant_generation_conflict|device_generation_conflict|device_binding_conflict|not_found|rate_limited|feature_unavailable`
    - `state=expected_zero|expected_positive`
    - `channel=unbound|bound|none`
  - `relieved`는 R15 경로로 발급된 경우다.
  - 식별자·grant·token·URL·예외 메시지는 tag와 log에 넣지 않는다.
  - Delegate 예외는 `outcome=error, reason=none`으로 기록한 뒤 그대로 전파한다. 관측 실패는 결과를 바꾸지 않는다.
  - Controller 응답(body·status·header)은 byte-identical이다. MeterRegistry가 없으면 no-op이다.
  - 기존 `ProductionMetricsConfiguration` filter와 Prometheus keep/labelkeep를 변경 없이 통과한다.
- R2. **Native 409 분류와 로컬 진단.**
  - 다음을 `conflict`로 분류한다.
    - strict problem code `GRANT_GENERATION_CONFLICT`, `IDEMPOTENCY_CONFLICT`
    - reissue 직후의 위 두 conflict
    - pending journal의 installation이 현재와 다른 `FOREIGN_JOURNAL`
  - 그 밖의 409·4xx·429/503·transport 의미는 기존과 같다.
  - 실패마다 기존 AsyncStorage에 고정 key `pinpop.native.share-grant-diagnostic.v1` 하나(최대 1KiB)를 기록한다.
    - Schema: `{schemaVersion:"native-share-grant-diagnostic.v1", lastFailure, consecutiveConflicts, lastAutomaticResetAt, automaticResetCount}`
    - `lastFailure`: null 또는 `{code, httpStatus, phase, expected, at}`
    - `code`: 위 problem code와 `RATE_LIMITED`, `FEATURE_UNAVAILABLE`, `NOT_FOUND`, `REQUEST_INVALID`, `OTHER_PROBLEM`, `TRANSPORT`, `INVALID_RESPONSE`, `COMMIT_REJECTED`, `FOREIGN_JOURNAL`의 닫힌 enum
    - `phase`: `INITIAL|REPLAY|REISSUE|REBIND|KNOWN_RETRY|POST_RESET`
    - `expected`: `ZERO|POSITIVE`
    - `at`: 분 단위 canonical UTC
    - 두 count: 0–99 상한
  - ID·credential·URL·user/session 정보는 저장·로그·전송하지 않는다.
  - 진단 기록은 설치 단위가 아니므로 자동 reset 뒤에도 유지한다. logout/withdrawal에서는 binding hint와 함께 공통 queue로 제거한다.
  - storage read/write 실패를 "없음"으로 취급하지 않는다.
- R3. **발생원 제거 B: 마지막 확정 generation.**
  - Native module에 `readLastCommittedGrantGeneration()`을 추가한다. private `grant-registration`이 없으면 null, 형식이 유효하면 그 generation(1..2^53−1)을 반환한다. 읽기 실패·형식 오류는 오류로 실패한다.
  - 새 journal의 expected는 `metadata?.generation ?? lastCommitted ?? 0`이다. pending journal 우선 원칙은 유지한다.
  - fallback 값은 서버 권위가 아니다. 결과는 기존처럼 서버 fence와 `generation === expected+1` 검사로만 수락한다.
- R4. **발생원 제거 A: 확장의 만료 grant 보존.**
  - `ShareVault`는 형식이 유효하고 marker가 같은데 만료만 된 grant와 ledger를 삭제하지 않고 `setupRequired`로 거절한다.
  - 형식 오류·marker 불일치·keychain 읽기 오류는 기존처럼 삭제한다.
- R5. **선제 갱신 창.**
  - foreground 확인에서 confirmed binding이 현재 grant binding과 같고 만료까지 48시간 미만이면 기존 경로로 갱신한다(기존 5분).
  - binding이 미확정이면 만료 전 unbound rotation을 하지 않는다는 기존 규칙은 유지한다.
- R6. **고착 복구 사다리.** 현재 cycle에서 아직 grant를 publish하지 않았는데 R2의 `conflict`가 나면 다음 순서로 처리한다.
  1. **확정 generation 재시도.** R3의 lastCommitted(또는 metadata generation)가 있고, 실패한 journal의 expected와 다르고, 이번 cycle에서 아직 시도하지 않았다면 재시도한다. 서버가 거절한 journal을 버리고 새 clientRequestId, expected=그 값, 현재 confirmed binding(없으면 null)으로 1회 발급한다. 거절된 요청은 서버에 credential을 만들지 않았으므로 orphan이 없다.
  2. **설치 reset.** 1이 없거나 실패했고 다음을 모두 만족하면 R7 reset을 1회 실행한다.
     - authenticated·sessionReady·AppState active이고 lifecycle이 취소되지 않았다.
     - 이번 cycle·현재 principal epoch의 process에서 아직 reset하지 않았다.
     - 진단 기록을 읽을 수 있고 `lastAutomaticResetAt`이 24시간 이내가 아니다.
     reset 전에 시각과 count를 먼저 기록하고(intent-first), 이 기록이 실패하면 reset하지 않는다.
  3. 그 밖에는 `unavailable`로 끝내고 R12의 진단 코드를 보인다. retry action은 기존처럼 제공하지 않는다.

  추가 규칙:
  - 같은 cycle의 rebind 단계(이미 publish한 뒤) conflict는 1·2 대상이 아니다.
  - blind 증가와 같은 installation 안의 새 key 반복은 금지한다.
  - quota 소비: conflict는 0회, 1은 1회, 2 경로는 최대 2회(unbound 발급 + rebind)이고 24시간 bound에 따라 하루 최대 2회다.
- R7. **Reset 내용.** Native module에 `resetShareInstallation()`을 추가한다.
  - 공통 shared lock 안에서 keychain grant·ledger, grant-mutation-journal, grant-registration, device-mutation-journal, device-registration, device-generation을 지우고, 새 installationId·installationGeneration(private + shared marker)을 원자적으로 기록한다.
  - `notification-preference`는 보존한다. `clearSharedState`(logout/withdrawal)는 byte-identical하게 유지한다.
  - JS는 공통 shared-state queue에서 owner/foreground fence를 진입 시와 실행 직전에 다시 확인하고, 같은 transaction에서 binding hint를 제거한다.
  - 이전 installation의 늦은 응답은 기존 native journal/installation CAS로 write·commit하지 못한다.
  - reset 직후 종료되어도 다음 실행은 새 installation의 일반 경로로 수렴하며, 추가 reset이 필요 없다.
  - logout clear와의 순서는 queue를 따르고, 취소된 lifecycle은 reset을 실행하지 않는다.
- R8. **Reset 뒤 발급과 알림.**
  - 같은 cycle에서 새 installation에 대해 expected 0, 새 key, `deviceRegistrationId=null`로 발급한다. 이전 installation binding은 쓰지 않는다.
  - composition이 installation epoch를 증가시킨다. 그러면 notification controller가 진행 중 작업을 취소하고, 새 installation에서 기존 조건(OS 허용·선호 미거부, prompt 없음)으로 재등록한다.
  - 새 epoch의 ACK·commit binding만 기존 rebind 경로로 1회 반영한다.
- R9. **식별자 fail-closed.**
  - `privateUUID`는 파일이 없을 때만 새 값을 만든다. 읽기 실패·보호 데이터 접근 불가·형식 오류는 덮어쓰지 않고 실패한다.
  - `prepareInstallation`은 shared marker가 없거나 값이 다를 때 기존 동작을 유지하고, 읽기 오류는 grant 삭제 없이 실패한다.
  - 이 실패는 해당 cycle을 `unavailable`로 끝내며 R6 대상이 아니다.
- R10. **확장 거절 원인 분리.** `ShareSubmission`에 `setupRequired`, `unsupportedLink`, `multipleItems`를 추가한다.

  | 결과 | 판정 근거 | 제목 | 본문 |
  | --- | --- | --- | --- |
  | setupRequired | vault의 grant 없음·만료·marker 불일치·keychain 실패(새 `grantUnavailable` 오류), 서버 401 | 도토링크 앱을 먼저 열어 주세요 | 앱을 열면 공유 준비가 다시 끝나요. 로그인이 풀려 있다면 다시 로그인한 뒤 공유해 주세요. |
  | unsupportedLink | 링크 parse 실패(`invalid`), 비지원 첨부(`unsupported`), 네이버 가져오기 비활성 링크 | 지원하지 않는 링크예요 | 게시물이나 릴스 링크를 공유해 주세요. |
  | multipleItems | `multiple`(첨부 2개 이상 또는 텍스트 안 URL 2개 이상) | 링크를 하나만 공유해 주세요 | 여러 항목이 함께 공유됐어요. 링크 하나만 골라 다시 공유해 주세요. |
  | rejected | 그 밖의 400/403/404/409/413/415/422, 설정 누락, 미해결 idempotency, payload 읽기 실패 | 공유 설정을 확인해 주세요(유지) | 기존 문장 byte 유지 |

  버튼은 모두 "닫기"이고 announce 지점은 기존 하나다. accepted·unknown·limitReached·updateRequired·tiktokDisabled·importHandoff의 동작과 5초 budget·confirmed-conflict 1회 복구는 유지한다.
- R11. **문구 계약 정합.**
  - generic `message.text` 줄은 ADR 0029 slot이 정확히 1회 매칭되도록 byte-identical하게 유지하고, 새 줄은 그 regex와 매칭되지 않는다.
  - 새 한국어 literal마다 English table에 영어를 추가한다(긴 문구 우선 순서).
    - "Open Dotolink first"
    - "Opening the app gets sharing ready again. If you're signed out, sign in and share again."
    - "This link isn't supported"
    - "Share a post or reel link."
    - "Share just one link"
    - "Several items were shared together. Pick one link and share again."
  - 영어 제목은 26자 이하이고, KakaoOTFBold 16pt에서 같은 상태의 한국어 제목보다 넓지 않다(실측 기록).
  - localization 검사의 제목 수(8→11)와 table 검사를 갱신한다.
  - `SharePresentation.displayed` 3곳, announce 1곳, `closeButton.setTitle("닫기", for: .normal)`, 확장 경계 토큰 금지는 유지한다.
  - owner 문구 검수 기록(검수자, UTC, commit)을 남긴다.
- R12. **설정 진단 표시.** 공유 준비가 unavailable이고 진단 기록이 있으면, 설정 화면의 기존 공유 준비 안내 아래에 두 줄을 표시한다.
  - "진단 코드 {httpStatus|000}-{code 약어}-{phase 약어}"
    - code 약어: GGC, IDC, GRR, RTL, FUN, NFD, RQI, OTP, TRN, IVR, CMR, FJN
    - phase 약어: INI, RPL, RIS, RBD, KRT, PRS
  - "문의 시 진단 코드를 알려 주세요."

  VoiceOver 이름·큰 글꼴·작은 화면을 유지하고, ready가 되면 사라진다. 기존 안내 문구와 retry 조건은 유지한다.
- R13. **선행 계약과의 관계(좁은 successor, Reviewed artifact 비수정).**
  - Reviewed `native-share-readiness-recovery`:
    - R3의 "5분 선제 갱신 유지"는 R5(binding 확정 시 48시간)로 좁게 대체한다.
    - R5의 "GRANT_REISSUE_REQUIRED만 1회"에 R6의 확정 generation 재시도 1회와 설치 reset 1회를 추가한다. blind 증가·무한 새 key 금지는 유지한다.
    - R6의 "세대 충돌 오류 유지"는 R6 사다리를 다 쓴 뒤에 적용한다.
    - R9의 "hint 외 새 durable state 없음"에 R2 진단 key 하나를 예외로 추가한다.
    - R13의 "old/pending key 임의 삭제 금지"는 서버가 거절해 credential이 없음이 확정된 journal을 버리는 경우만 예외로 한다.
    - 그 spec의 Swift module/확장 비변경 non-goal은 R3·R4·R7·R9·R10으로 대체한다.
  - Reviewed `native-async-extraction-push` R16의 high-water fence는 R15 조건에서만 좁게 완화한다. "stale·gap PUT/DELETE는 newer credential/token을 생성·교체·철회·부활시키지 못한다"는 핵심은 유지한다.
  - ADR 0010의 서버 인증 권위와 ADR 0027의 확장 grant-only 경계는 유지한다.
- R14. **검증 의무.**
  - Work와 closure E에서 확정 경로를 합성 통합으로 재현하고 새 빌드에서는 고착되지 않음을 확인한다. 확정 경로는 확장의 만료 grant 처리 → expected 결정 → 409 → 영구 replay 순서다.
  - 기존 빌드가 남긴 expected 0 pending journal이 R6와 R15로 회복됨을 확인한다.
  - 첫 로그인 흐름의 다음 겹침이 영구 반복 없이 끝남을 확인한다.
    - 앱 쪽 요인: KakaoTalk 전환, 권한 alert의 inactive→abort, 튜토리얼에서 인스타그램 이동.
    - 발급 쪽 요인: pending replay, reissue expected+1, unbound→bound rebind.
- R15. **기존 빌드 구제(서버, 비활성 tombstone 조기 정리 후 1세대 재발급).**
  - `issueGrantTransaction`에서 replay row가 없고 다음을 모두 만족하면, 같은 transaction에서 그 owner+installation의 grant row를 삭제하고 generation 1을 발급한다.
    - `expectedGrantGeneration == 0`이고 high-water H ≥ 1이다.
    - 그 owner+installation에 활성 grant(`revoked_at is null and expires_at > now`)와 살아 있는 replay envelope가 없다.
    - 최신 row의 `installation_generation`이 요청의 installationGeneration과 같다.
    - 세션 check가 ELIGIBLE이다. 이 확인은 삭제 전에 한다.
    - device 검사와 quota 소비(1회)가 성공한다.
  - 발급 결과는 기존 응답 형식과 같다. 기존 클라이언트의 expected 0 journal이 replay되면 generation 1(=0+1)을 수락한다.
  - 조건 중 하나라도 맞지 않으면 기존과 같은 응답(`GRANT_GENERATION_CONFLICT` 등)을 반환한다.
  - `UNIQUE(owner, installation, generation)`, `UNIQUE(owner, installation, client_request_id)`, active row partial unique index를 위반하지 않는다.
  - extraction job·receipt replay·retention/rekey sweep에 회귀가 없다.
  - 늦은 PUT은 활성 credential을 생성·교체·부활시키지 못한다.
  - DB migration과 권한 provisioning 변경은 없다. Work는 API runtime role이 grants `DELETE`를 실제로 가지고 있는지 확인한 근거를 남긴다. 권한이 없으면 구현을 멈추고 material reapproval로 돌아간다.

## API / Data / UI Contract

- Backend API:
  - path·DTO·problem code·status는 변경하지 않는다.
  - PUT grant의 의미는 R15 조건에서만 바뀐다. 비활성 tombstone만 남은 설치의 expected 0 요청은 conflict 대신 generation 1을 발급한다.
- Persistence / migration:
  - DB migration은 없다. R15는 기존 table의 비활성 row를 transaction 안에서 삭제한다. Worker가 30일 뒤 지우는 대상과 같은 row다.
  - Native-local로 R2 진단 key 하나를 추가한다. 기존 private 파일·keychain·shared marker는 R3/R7이 읽고 다시 쓴다.
  - 기존 journal·hint schema는 유지한다.
- Shared types: 변경 없음.
- Web UI: 변경 없음.
- Native UI: 공유 확장 R10의 세 상태와 영어 표기, 설정 화면 R12의 진단 코드 한 줄.
- Security / privacy:
  - 재발급·reset·R15는 서버가 확인한 현재 principal·eligible 세션의 같은 owner+installation에서만 일어난다.
  - 활성 credential이 있으면 R15는 동작하지 않는다.
  - host credential을 확장에 주지 않는다.
  - 진단과 메트릭에는 식별자·credential·URL이 없다.
  - 알림 선호를 보존한다.
  - 만료 grant 보존은 서버가 이미 무효화한 credential을 기존 접근 그룹 안에만 남긴다.
- Observability: R1 counter를 추가하며, R15 구제 건수는 `outcome=relieved`로 센다. infra 설정 변경과 클라이언트 원격 telemetry는 없다.

## Domain Impact

Domain references:
- `docs/rules/domains/README.md`
- `docs/rules/domains/auth-identity.md`
- `docs/rules/domains/input-sources.md`
- `docs/rules/domains/ops-observability.md`

Handoff impact:
- auth-identity -> input-sources: 서버가 확인한 현재 principal·eligible session만 ingestion grant를 재발급·구제하고 설치 단위 reset을 실행한다(Core Rules 1·4, Security And Telemetry). logout·owner 변경의 private-state invalidation과 공통 queue 순서를 유지한다.
- auth-identity -> input-sources: 공유 확장은 grant 없음·만료·서버 401을 setupRequired로, 비지원 입력·다중 항목을 별도 문구로 구분한다(Failure and Fallback). 만료 grant는 접근 그룹 안에 보존하되 host credential은 확장에 주지 않으며, 원문 URL은 로그·메트릭에 넣지 않는다(Privacy and Security).
- input-sources -> ops-observability: grant 발급·철회·구제 결과를 닫힌 outcome/reason/state/channel enum counter로 전달한다(Telemetry Principles 2·3, UI 문구와 운영 reason code 분리). Ops는 grant 권한을 결정하지 않는다(Does Not Own: share authorization).

Deviations:
- None

No affected domain reason: N/A

CBT impact: Not applicable: Caption/Body/Visible Text 수집·coverage·provenance·omitted reason과 원본 URL 보관을 변경하지 않는다. 접수 전 자격·입력 형식 판정만 다룬다.

## Implementation Plan

- Expected modules/files:
  - Backend:
    - extractionjob port out `NativeExtractionAccessObservation`
    - application service decorator `ObservedNativeExtractionAccessService`
    - infrastructure Micrometer adapter
    - `ExtractionJobApiBootstrapConfiguration` 조합
    - `JdbcNativeExtractionAccessService`(R15)
    - 각 단위·bootstrap 테스트, `ProductionMetricsConfigurationTest`, 새 Testcontainers PostgreSQL 통합 테스트 `JdbcNativeExtractionAccessGrantReliefIntegrationTest`
  - Native module: `PinPopShareIngestionModule.swift`(`readLastCommittedGrantGeneration`, `resetShareInstallation`, fail-closed), 필요 시 `PinPopMutationJournalStore.swift`, `index.ts`.
  - Host: `features/extraction-jobs/`(expected 결정, 48시간 창, 분류, 진단 store, 사다리, notification epoch), `src/app/native-extraction-registration.tsx`, `features/app-settings/`.
  - 확장: `ShareVault`, `ShareContract`, `ShareClient`, `ShareViewController`, `SharePresentation`.
  - 기타: localization·mutation-boundary·registration composition·SwiftPackage contract 회귀 테스트, current-state.
- Sequence:
  1. Approved spec과 Planned Work를 develop에 선병합한다.
  2. API role의 grants DELETE 권한을 확인한다.
  3. Backend counter와 R15 구제 경로를 PostgreSQL 통합 테스트와 함께 구현한다.
  4. Swift module의 fail-closed·확정 generation 읽기·reset 함수를 구현한다.
  5. Host의 expected 결정·48시간 창·분류·진단·사다리·epoch 조합을 구현한다.
  6. 확정 경로·첫 로그인 겹침·crash·logout 합성 통합을 작성한다.
  7. 확장의 만료 보존·원인별 결과·문구·영어를 구현하고 localization/branding 검사를 갱신한다.
  8. 설정 진단 표시를 구현한다.
  9. Native·Backend baseline, Swift parse·simulator, 실기기 manual, owner 문구 검수, 독립 verifier/reviewer를 거친다.
  10. Work 병합 뒤 fixed E closure를 진행한다.
- Contract impact:
  - API/DTO/DB schema/Shared/infra 변경은 없다.
  - PUT grant 의미가 R15 조건에서만 바뀌며, 선행 Reviewed 조항은 R13 범위로만 승계한다.
  - 새 ADR은 필요하지 않다.
- Verification approach:
  - Native: 실제 두 등록 hook와 App composition에 fake clock, 지연·abort HTTP, 보존된 native vault/journal/registration/AsyncStorage fake를 써서 R3·R5–R8·R14를 통합 검증한다.
  - Backend: decorator·bootstrap·MeterFilter를 검증하고, R15를 실제 PostgreSQL 통합 테스트로 검증한다.
  - 확장: Swift parse, SwiftPackage, simulator, 실기기로 검증한다.
  - 마지막에 harness:check를 실행한다.
- Risks and rollback:
  - `grant-registration`도 손실됐거나 서버가 응답 유실로 앞서 나간 경우는 B로 해결되지 않는다. 이때는 R6 reset이 bounded로 처리한다.
  - R15는 활성 credential이 없을 때만 동작한다. 같은 owner는 logout이나 재설치로도 새 grant를 받을 수 있으므로 권한 상승은 없다.
  - R15가 삭제하는 row는 Worker가 30일 뒤 지우는 비활성 row다.
  - 기존 빌드는 이후에도 만료 grant를 지운다. 그래서 백엔드 배포 뒤에도 만료 뒤 첫 공유 1회는 실패하고, 앱을 열면 R15로 회복된다.
  - 48시간 창은 quota를 소폭 더 쓴다.
  - 새 문구는 ADR 0029 branding small 범위 밖이다.
  - Rollback은 Work forward revert다. revert하면 R15 경로만 사라지고, 삭제된 비활성 row는 복구하지 않는다. 서버 데이터와 credential을 임의로 reset하지 않는다.
  - 백엔드 배포는 DevOps가 맡는다. 기존 빌드는 배포 뒤부터 구제된다.

## Work Items

- `implement-share-grant-conflict-recovery`

## Acceptance Criteria

- [ ] AC1: Backend issue/revoke 결과마다 counter가 정확히 1회 증가하고 R1의 닫힌 tag만 쓴다.
  - 모든 Reason과 성공·구제·예외 경로가 대응된다.
  - 식별자 sentinel이 0건이고, 관측 실패가 결과를 바꾸지 않는다.
  - controller 응답은 불변이다.
  - MeterFilter를 통과하고, Prometheus 이름이 keep/labelkeep와 일치한다(infra 변경 없음).
- [ ] AC2: R2 분류 대상만 conflict이고, 다른 409·4xx·429/503·transport는 기존과 같다.
  - 진단 기록이 schema·1KiB·상한·무식별자 조건을 지킨다.
  - logout에서 제거되고 reset 뒤에는 유지된다.
  - storage 실패는 fail-closed다.
- [ ] AC3: keychain grant가 없고 `grant-registration`이 N이면 새 journal이 expected N으로 발급돼 ready가 된다.
  - 파일이 없으면 expected는 0이다.
  - 파일 읽기 실패나 형식 오류는 0으로 fallback하지 않고 unavailable이 된다.
  - 결과 수락은 expected+1 검사로만 한다.
- [ ] AC4: 확장이 만료만 된 grant를 보존하고 setupRequired로 안내한다. 형식 오류·marker 불일치는 기존처럼 삭제한다. 그 뒤 앱 foreground에서 기존 generation으로 정상 재발급된다.
- [ ] AC5: binding이 확정되고 일치할 때 만료까지 48시간 미만이면 foreground에서 갱신하고, 48시간 이상이면 갱신하지 않는다. binding이 미확정이면 만료 전 unbound rotation이 없다.
- [ ] AC6: 복구 사다리가 다음 순서로 동작한다.
  - 확정 generation 재시도 1회.
  - bound 조건을 만족한 reset 1회. 새 installation, 지정 상태 삭제, 알림 선호 보존, hint 제거, 같은 cycle에서 expected 0·unbound 발급을 확인한다.
  - unavailable.
  - 같은 process 재발, 24시간 내 재발, 진단 storage 실패, rebind 단계 conflict에서는 reset이 없다.
  - blind 증가가 없고 quota 상한을 지킨다.
- [ ] AC7: background·logout·withdrawal·owner 변경·abort 중에는 reset이나 새 owner write가 없다.
  - 이전 installation의 늦은 응답이 write·commit되지 않는다.
  - reset 직후·발급 전·발급 후 종료와 재시작이 추가 reset 없이 수렴한다.
  - `clearSharedState`는 불변이다.
- [ ] AC8: reset 뒤 notification controller가 권한·선호 조건에 따라 prompt 없이 새 installation에서 재등록한다.
  - 이전 binding을 쓰지 않고, 새 binding으로 rebind가 1회 일어난다.
  - 알림 끔·미허용은 유지된다.
  - 같은 token의 이전 device row supersede가 합성 서버에서 확인된다.
- [ ] AC9: privateUUID·shared marker 읽기 실패에서 식별자 재생성이나 grant 삭제가 없다. 최초 설치(파일 없음)는 기존처럼 생성된다.
- [ ] AC10: 확장이 R10 표대로 네 결과를 구분해 표시하고 announce한다.
  - setupRequired: grant 없음·만료·401
  - unsupportedLink: `/share/…`, 비지원 경로·첨부, 비활성 네이버
  - multipleItems: 첨부 2개, URL 2개
  - 그 밖은 generic rejected
  - 기존 상태와 budget·conflict 복구에 회귀가 없다.
- [ ] AC11: ADR 0029 slot이 정확히 1회 그대로 남는다.
  - 새 한국어 literal 전부에 영어가 있다.
  - 제목은 11개이고, 영어 제목은 26자 이하이며 실측 폭이 한국어 제목 이하다.
  - owner 문구 검수 기록이 있다.
  - localization·mutation-boundary 검사가 통과한다.
- [ ] AC12: unavailable일 때 설정 화면에 진단 코드와 안내가 보이고 ready에서 사라진다. VoiceOver·320/402dp·큰 글꼴에서 잘림이 없다.
- [ ] AC13: 확정 경로의 합성 재현에서 새 빌드는 409 고착 없이 회복한다.
  - 기존 빌드가 남긴 expected 0 pending journal과 keychain 없는 상태도 사다리로 회복한다.
  - 첫 로그인 겹침 조합은 영구 반복 없이 성공하거나 bound 종료로 끝난다.
- [ ] AC14: 실기기 manual(로컬 서버 사용, 운영 DB 미사용)에서 다음을 확인한다.
  - 발급 뒤 기기 시계를 8일 앞으로 옮기고 인스타그램에서 공유하면 setupRequired 문구가 나오고, 앱을 열면 회복한다.
  - 서버 high-water를 앞서게 해 conflict를 유도하면 사다리·bound 종료와 진단 코드가 확인된다.
  - 새 설치 후 첫 로그인 뒤 공유 결과를 기록한다. 대상은 Kakao(KakaoTalk 전환)와 Apple 로그인, 알림 권한 alert, 튜토리얼에서 인스타그램 이동이다.
  - 확장의 원인별 문구를 한국어·영어 기기에서 확인한다.
  - 미확인 범위(VoiceOver 등)는 그대로 기록한다.
- [ ] AC15: R15의 PostgreSQL 통합 테스트로 다음을 확인한다.
  - 비활성 tombstone만 있을 때 expected 0이 generation 1로 발급되고, 기존 클라이언트의 수락 조건(expected+1)과 `outcome=relieved` counter를 만족한다.
  - 활성 grant가 있거나, installationGeneration이 다르거나, 세션이 ineligible이거나, quota가 초과됐거나, replay row가 있으면 기존 응답과 같다.
  - unique 제약과 index를 위반하지 않는다.
  - 기존 Job·replay·retention/rekey sweep에 회귀가 없다.
  - 늦은 PUT이 활성 credential을 교체하지 않는다.
  - API runtime role의 grants DELETE 권한 확인 근거가 기록돼 있다.
- [ ] AC16: Native typecheck/runtime, Backend be:check aggregate, 최종 harness:check가 통과한다.
  - diff가 Path scope 안에 있다.
  - API/DTO/DB schema·권한/Shared/infra/배포 변경과 실제 provider·운영 DB 조작이 없다.
  - current-state가 실제 경계만 기록한다.

## Verification Plan

Validation contract: spec-impact-v1

| Phase | Work ID | Targets |
| --- | --- | --- |
| work | implement-share-grant-conflict-recovery | none |
| closure | N/A | none |

- Automated:
  - `none`은 추가 target이 없다는 뜻이며 actual 하한은 그대로 적용된다.
  - Work의 최종 `pnpm run harness:check`가 다음을 선택한다: Backend main source의 be:check aggregate(R15 PostgreSQL 통합 테스트 포함), Native typecheck/runtime, current-state의 repository full-depth policy.
  - Closure E 준비는 Work merge M^1..M의 backend·native 하한을 실행한다. source-free final은 완료 문서 gate다.
- Manual / feature integration beyond the selected app/package baseline:
  - Work 단계(자동·정적):
    - 실제 두 등록 hook와 App composition의 fake-clock 통합으로 AC2–AC8·AC13을 실행한다. 보존 저장소를 둔 재시작, abort, 응답 유실을 포함한다. baseline에 포함되면 중복 실행하지 않는다.
    - 확장·module Swift는 harness가 실행하지 않으므로 `xcrun swiftc -parse`와 SwiftPackage contract tests(macOS 또는 simulator)로 AC4·AC9–AC11의 자동 판정 부분을 확인한다. loopback 서버가 필요한 기존 네트워크 테스트는 Closure의 simulator 실행에서 확인한다.
    - AC11의 ADR 0029 slot·영어 table·제목 수·글자 수와 AC12의 표시·숨김·VoiceOver 라벨은 자동 테스트로 확인한다.
  - Closure E 단계(수동, Work 병합 뒤):
    - AC14 실기기 manual. 로컬 서버를 쓰고 운영 DB·배포는 쓰지 않는다.
    - 생성 확장의 simulator 상태별 확인(한국어·영어)과 `verify-ios-simulator.sh` SwiftPackage 실행(AC4·AC10).
    - 영어 제목 KakaoOTFBold 16pt 실측과 owner 문구 검수 기록(AC11).
    - 320/402dp·큰 글꼴 렌더(AC12)와 식별자 fail-closed 기기 확인(AC9).
    - Closure E는 Work의 통합 recipe 적용성도 다시 확인한다. 수동 항목이 실패하거나 미수행이면 Closure를 완료하지 않는다.

## Verification Results

Result: Pending
Base ref: TODO

- Command: TODO
  - Result: Pending

## Verification Review

Verdict: Pending

- AC1: Pending
- AC2: Pending
- AC3: Pending
- AC4: Pending
- AC5: Pending
- AC6: Pending
- AC7: Pending
- AC8: Pending
- AC9: Pending
- AC10: Pending
- AC11: Pending
- AC12: Pending
- AC13: Pending
- AC14: Pending
- AC15: Pending
- AC16: Pending

## Open Decisions

Blocking decisions: No

- Resolved: 사용자 지시에 따라 Work item은 1개이며 Backend 관측만 먼저 병합하는 경로는 두지 않는다.
- Resolved: 발생원 제거는 B(앱의 마지막 확정 generation)를 필수로, A(확장의 만료 grant 보존)를 보조로 함께 넣는다.
- Resolved: 복구 사다리는 확정 generation 재시도 1회 → 설치 reset 1회(cycle·process·24시간 bound, intent-first) → unavailable 순서다. reset은 알림 선호를 보존하는 전용 함수로 하고 logout 동작은 불변이다.
- Resolved: 선제 갱신 창은 binding이 확정됐을 때 48시간이다.
- Resolved: generic 확장 문구는 ADR 0029 slot 보존을 위해 byte 유지하고 원인별 문구 3개를 추가한다.
- Resolved: 사용자 요청에 따라 기존 빌드 구제(R15)를 포함한다. API role의 DELETE 권한이 없으면 구현 전에 material reapproval로 돌아간다.
- Question(비차단): "새로 설치한 직후 실패" 제보가 재설치 직후인지, 수일 뒤 재발인지 확인한다. AC14로 함께 관찰한다.
