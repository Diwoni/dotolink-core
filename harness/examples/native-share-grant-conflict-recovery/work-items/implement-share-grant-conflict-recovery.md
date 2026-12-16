# Work Item: 공유 자격 세대 고착 제거·복구·기존 빌드 구제, 확장 원인별 안내, 발급 관측

Status: Implemented
Feature slug: `native-share-grant-conflict-recovery`
Work ID: `implement-share-grant-conflict-recovery`
Approved spec ref: 8c796df1cf457ac02d357e1633ba15619349b506
Surfaces: backend, native, repository
Path scope: backend/src/main/java/com/pinpop/extractionjob/application/port/out/NativeExtractionAccessObservation.java, backend/src/main/java/com/pinpop/extractionjob/application/service/ObservedNativeExtractionAccessService.java, backend/src/main/java/com/pinpop/extractionjob/infrastructure/observability/MicrometerNativeExtractionAccessObservation.java, backend/src/main/java/com/pinpop/extractionjob/infrastructure/persistence/JdbcNativeExtractionAccessService.java, backend/src/main/java/com/pinpop/extractionjob/bootstrap/ExtractionJobApiBootstrapConfiguration.java, backend/src/test/java/com/pinpop/extractionjob/application/service/ObservedNativeExtractionAccessServiceTest.java, backend/src/test/java/com/pinpop/extractionjob/infrastructure/observability/MicrometerNativeExtractionAccessObservationTest.java, backend/src/test/java/com/pinpop/extractionjob/infrastructure/persistence/JdbcNativeExtractionAccessGrantReliefIntegrationTest.java, backend/src/test/java/com/pinpop/extractionjob/infrastructure/persistence/JdbcExtractionJobRetentionIntegrationTest.java, backend/src/test/java/com/pinpop/extractionjob/bootstrap/ExtractionJobApiBootstrapConfigurationTest.java, backend/src/test/java/com/pinpop/opsobservability/bootstrap/ProductionMetricsConfigurationTest.java, docs/architecture/current-state.md, frontend/apps/native/ios-share-extension/ShareClient.swift, frontend/apps/native/ios-share-extension/ShareContract.swift, frontend/apps/native/ios-share-extension/SharePresentation.swift, frontend/apps/native/ios-share-extension/ShareVault.swift, frontend/apps/native/ios-share-extension/ShareViewController.swift, frontend/apps/native/ios-uitests/SwiftPackage/Tests/PinPopShareExtensionContractTests/ShareCompatibilityTests.swift, frontend/apps/native/ios-uitests/SwiftPackage/Tests/PinPopShareExtensionContractTests/ShareContractTests.swift, frontend/apps/native/modules/pinpop-share-ingestion/index.ts, frontend/apps/native/modules/pinpop-share-ingestion/ios/PinPopMutationJournalStore.swift, frontend/apps/native/modules/pinpop-share-ingestion/ios/PinPopShareIngestionModule.swift, frontend/apps/native/src/app/ios-system-localization.config.test.ts, frontend/apps/native/src/app/native-extraction-registration.component.test.tsx, frontend/apps/native/src/app/native-extraction-registration.tsx, frontend/apps/native/src/features/app-settings/, frontend/apps/native/src/features/extraction-jobs/
Acceptance criteria: AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8, AC9, AC10, AC11, AC12, AC13, AC14, AC15, AC16
Depends on: N/A
Owner: diwoni
Merged ref: TODO
Verification base ref: 8c796df1cf457ac02d357e1633ba15619349b506
Verification result: Pass
Verified by: pinpop-verifier+share_grant_reverify
Verified at: 2026-11-23T05:19:00Z
Review result: Pending
Reviewed by: TODO
Reviewed at: TODO

## Scope

- R1 Backend: counter, decorator, bootstrap 조합과 MeterFilter/Prometheus 이름 정합. Controller와 API는 불변이다.
- R15 Backend: 비활성 tombstone 조기 정리 후 1세대 재발급과 PostgreSQL 통합 테스트. API role의 grants DELETE 권한을 확인한다.
- R3·R7·R9 Native module: 확정 generation 읽기, 알림 선호를 보존하는 reset, 식별자 fail-closed. 최초 설치 생성과 `clearSharedState`는 유지한다.
- R2·R3·R5·R6·R8 Host:
  - expected 결정과 48시간 갱신 창.
  - 409 분류와 진단 store, 복구 사다리.
  - installation epoch 조합과 알림 재등록·rebind.
  - 확정 경로·첫 로그인 겹침·crash·logout 합성 통합.
- R4·R10·R11 확장: 만료 grant 보존, `grantUnavailable` 오류, 세 결과·문구·영어, ADR 0029 slot 보존, localization·SwiftPackage 검사 갱신.
- 그 밖: R12 설정 진단 표시, R14 실기기 manual 기록, current-state 갱신.

## Merge Safety

- Approved spec과 이 Planned Work가 develop에 먼저 병합된 뒤 시작한다.
- spec·review·다른 Work와 Reviewed artifact(`native-share-readiness-recovery`, `native-async-extraction-push`, `ios-english-display-mode`)는 수정하지 않는다.
- Backend 관측·구제, 앱의 발생원 제거·복구, 확장 문구를 한 PR로 병합한다. reset만 있고 알림 재등록은 없는 중간 상태는 병합하지 않는다.
- 다음은 byte 그대로 유지한다.
  - `clearSharedState`
  - 기존 journal·hint schema와 native CAS
  - 기존 확장 상태와 `closeButton.setTitle("닫기", for: .normal)`
  - ADR 0029 generic 문장
- DB migration·권한 provisioning, Shared/Web/infra, manifest·lockfile·plugin·app.config는 수정하지 않는다. 범위 밖 수정이 필요하거나 API role에 grants DELETE 권한이 없으면 중단하고 material reapproval로 돌아간다.
- evidence 뒤 source가 바뀌면 미병합 evidence commit을 버리고 최신 source 위에 verifier/reviewer chain을 다시 구성한다.
- `ios-english-display-mode` closure E가 `SharePresentation.swift`에 결속돼 있으면, 그 closure E가 고정된 뒤에 이 Work를 병합하도록 조율한다.

## Verification Plan

- Parent `spec-impact-v1` work row(`none`)와 actual current-diff 하한을 함께 검증한다.
  - 하한: Backend be:check aggregate, Native typecheck/runtime, repository full-depth policy.
  - command/exit/count/duration, comparison base V와 candidate를 기록한다.
- 실행 검사:
  - `pnpm run native:typecheck`, `pnpm run map:native:test`, `pnpm run be:check`
  - focused 테스트: Backend decorator/adapter/bootstrap/ProductionMetrics/R15 PostgreSQL 통합, Native grant·notification hook·registration composition·localization·mutation-boundary
  - 최종 `pnpm run harness:check`
- Swift 검증(Work): 확장·module `xcrun swiftc -parse`, SwiftPackage contract tests(macOS 또는 simulator).
- AC13 합성 통합 시나리오:
  - 만료 grant 처리 → keychain 없음 + registration N → expected N으로 회복
  - 기존 expected 0 pending journal의 사다리 회복
  - reset 뒤 installation epoch로 알림 재등록과 새 binding rebind 1회
  - 첫 발급 abort, 권한 alert의 inactive, background 복귀, 120초 경과 reissue, unbound→bound rebind 조합
  - rebind 단계 conflict, logout·owner 변경과 reset의 순서
- Closure E로 옮긴 수동 검사(Work 판정 대상 아님): AC14 실기기, 생성 확장 simulator 상태별 확인, 영어 제목 실측, owner 문구 검수, 320/402dp·큰 글꼴 렌더, 식별자 fail-closed 기기 확인.
- 독립 verifier와 reviewer(contract)가 실제 로그와 AC를 대조한다. 자동 검사 결과를 실제 OS·APNs·운영 성공으로 주장하지 않는다.

## Verification Results

Result: Pass

- Evidence binding:
  - Approved ref / exact comparison V: `8c796df1cf457ac02d357e1633ba15619349b506`. Approved after material reapprovals #2681 and #2683.
  - Source candidate C: `56b7aeda1cba8614c9985468f53c8d1f4df1a53d` (`d6ce81fc6` → `a6e1918dc` → `56b7aeda1`).
  - Independent verifier `pinpop-verifier+share_grant_reverify`, `2026-11-23T05:19:00Z`.
  - Earlier candidates are not reused as current Pass evidence:
    - `97b5fb58c` failed: a Path scope violation (port/in change) and missing synthetic integration evidence.
    - `d6ce81fc6` was Partial: the renewal-conflict false ready (B1) and missing integration evidence.
- Scope:
  - All 29 changed paths are inside this item's Path scope.
  - `application/port/in/` and `clearSharedState` are byte-identical to V.
  - No API/DTO/migration/Shared/Web/infra/manifest change.
  - The Approved spec and this item's static contract were byte-identical to V before this evidence commit.
- Command: `npx vitest run --project native frontend/apps/native/src/features/extraction-jobs/ frontend/apps/native/src/app/` on C.
  - Result: Pass; 56 files / 876 tests, failures 0. The verifier repeated the recovery describe and the diagnostic tests twice: 98/98 each time.
- Command: `frontend/apps/native/node_modules/.bin/tsc --noEmit -p frontend/apps/native` on C.
  - Result: Pass; exit 0.
- Command: `xcrun swiftc -parse` for the 7 share extension files and 5 share-ingestion module files.
  - Result: Pass.
  - The verifier also compiled and ran the new integer check with real JSONSerialization output: `5` and 2^53−1 are accepted; `1.5`, `1.0` and `true` are rejected. Writer output from Int and Double bridges stays integer text.
- Command: SwiftPackage contract tests via macOS `swift test`, using the same source copy as `verify-ios-simulator.sh`.
  - Result: ShareContractTests 19 tests: 5 skipped, 0 failed.
  - ShareCompatibilityTests: all pass except 2–3 existing loopback-origin network tests that need `PINPOP_SHARE_TEST_ORIGIN`, `PINPOP_TIKTOK_TEST_ORIGIN` or `PINPOP_POLICY_TEST_ORIGINS`. Those run in the Closure simulator step. The new setupRequired/401 tests pass.
- Command: `cd backend && ./gradlew check`. Backend bytes are identical across `a6e1918dc` and C.
  - First run, started 13:52:53 KST after `a6e1918dc`: exit 1 with `NoSuchFileException` on the in-progress test results file. A stale earlier harness run sharing the build directory had been stopped. This is not a test result and is not used as evidence.
  - Clean rerun: exit 1 in 47m30s; 7,793 tests, 1 failed, 1 skipped. The single failure was `QualitySourceContextIntegrationTest` `initializationError` "Could not connect to Ryuk at localhost:50382" (Testcontainers environment).
  - That class lives in `placeresolution` and is unchanged from V. Re-run alone with `./gradlew test --tests '*QualitySourceContextIntegrationTest'`: exit 0, 7/7 pass.
  - Focused backend classes on the same backend bytes all pass, failures 0:
    - `ObservedNativeExtractionAccessServiceTest` 4
    - `MicrometerNativeExtractionAccessObservationTest` 1
    - `JdbcNativeExtractionAccessGrantReliefIntegrationTest` 9
    - `JdbcExtractionJobRetentionIntegrationTest` 50
    - `ExtractionJobApiBootstrapConfigurationTest` 7
- Candidate `harness:check`:
  - Before this evidence commit, `harness:check` stopped at "current source diff must match exactly one Planned work item; found 2".
  - Cause: the broad Planned `runtime-environment-simplification/simplify-server-runtime-gates` (#1664) also covers `backend/src/`, `frontend/apps/native/` and current-state.
  - Including this work item in the diff resolves the selection. The final gate runs on the evidence head and is recorded with the reviewer evidence.
- AC1: Pass.
  - The decorator counts each issue/revoke result exactly once with closed labels; relief is carried by the in-scope `ReliefSignal`.
  - Production MeterFilter and prod keep/labelkeep admit it, and controller responses are unchanged.
- AC2: Pass.
  - Conflict classification is tested: GGC, IDC, conflict after reissue, FOREIGN_JOURNAL.
  - The diagnostic schema stays within 1KiB, holds no identifiers, is removed on logout and kept across reset, and storage failure is fail-closed.
  - The conflict streak ends on other outcomes and on success.
- AC3: Pass. Expected generation is `metadata ?? lastCommitted ?? 0`. A malformed or fractional committed generation fails closed. Acceptance uses only the expected+1 check.
- AC5: Pass. A matching bound grant within 48 hours renews; one 7 days out does not; an unresolved binding does not rotate.
- AC6: Pass.
  - The ladder runs known retry, then one reset, then unavailable.
  - Recurrence in the same process or within 24 hours, and diagnostic storage failure, do not reset again.
  - A same-cycle rebound conflict keeps the published grant.
  - A matching-binding renewal conflict goes through the ladder.
- AC7: Pass.
  - Background right after the native reset, followed by a cold restart on preserved state, converges without a second reset.
  - An owner change or logout/withdrawal during an in-flight conflict does not reset.
  - Late responses are fenced by native journal/installation CAS.
  - `clearSharedState` is unchanged.
- AC8: Pass.
  - The composed harness shows notification re-registration on the new installation with no prompt and no preference write, exactly one rebind, and OFF preserved.
  - On the synthetic server, the same owner/token on the reset installation revokes the old device row.
- AC13: Pass.
  - Confirmed path: expired grant handled → keychain missing → expected N recovered.
  - A legacy expected-0 journal recovers.
  - A permission-alert inactive→active interruption followed by conflict recovers with one reset.
  - Existing lost-PUT, reissue and rebind baselines pass.
- AC15: Pass.
  - The relief integration test passes 9/9 on PostgreSQL: generation 1 over swept or expired tombstones, exact replay, then rotation; live grant, live replay, different generation, positive stale, ineligible and quota all keep the fence; closed counter; device supersede.
  - Retention tests are updated to R15.
  - The API runtime DELETE privilege is supported by:
    - `infra/postgresql/runtime/provision-auth-runtime.sql:1518-1535`, which grants DELETE on `native_share_ingestion_grants` to `pinpop_auth_runtime`
    - `ExtractionJobSchemaRequirement.java:185-195`, which requires it at startup
    - `infra/postgresql/tests/native-async-extraction-v11.sh:136-141`
  - This is static evidence, not a production DB measurement.
- AC4, AC9, AC10, AC11, AC12: Pass for the Work-phase automatic and static part.
  - AC4: ShareVault keeps an only-expired grant and deletes on malformed format or marker mismatch.
  - AC9: identifiers fail closed when unreadable.
  - AC10: setupRequired, unsupportedLink, multipleItems and generic rejected are mapped, and payload read failure becomes rejected.
  - AC11: the ADR 0029 slot appears exactly once, there are 6 English phrases and 11 titles, all at most 26 characters.
  - AC12: the diagnostic code show/hide and VoiceOver label are covered.
  - The manual parts move to Closure E per reapproval #2683.
- AC14: Closure E target (real-device manual).
- AC16: Pass for the candidate.
  - Path scope, no contract change, and current-state boundary wording all hold.
  - Native typecheck/runtime pass.
  - Backend aggregate passes except the unchanged environment-only Testcontainers Ryuk failure, which passes alone.
  - The final `harness:check` on the evidence head is recorded with the reviewer evidence.
- Blocking findings: 0. Resolved: B1, B2, N1, N2, N4, N6.
- Non-blocking: these remain.
  - `automaticReset` advances the epoch even if the native reset did not run (safe and bounded).
  - No dedicated test for reset under OS-denied notifications.
  - The keep-ready decision on device-rebind conflict deserves reviewer attention.
  - A malformed diagnostic record reads as empty.
  - The reset's three file writes are not atomic, but converge.

## Review Results

Result: Pending

- Finding: Pending
