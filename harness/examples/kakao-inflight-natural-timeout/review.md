# Review: Kakao in-flight 강제 취소 의존 제거와 cancellation 500 복구

Status: Complete
Result: Pass
Feature slug: `kakao-inflight-natural-timeout`
Change class: contract
Reviewed by: codex.pinpop-reviewer.kakao-closure
Reviewed at: 2026-09-09T03:31:03Z
Base ref: caaba5ea122b6d46e9b5a05501f5eb5544d53ac4
Implementation ref: caaba5ea122b6d46e9b5a05501f5eb5544d53ac4
Execution approval checked: Not required
Execution command checked: N/A

## Reviewed Scope

- Spec: `docs/specs/features/kakao-inflight-natural-timeout/spec.md`
- Work items: `docs/specs/features/kakao-inflight-natural-timeout/work-items/*.md`
- Diff: Approved spec `1d3a384e6990eb44a8e0b23eaa1f043af8a349f6`, W1 `04a018205550d69c506d4926d8347ce3032c83c9`의 승인된 backend/test 25개 경로, W2 `7a3018730feb28c022132b0ee9722e17615aa940`의 `docs/architecture/current-state.md`와 exact D의 source-free closure candidate를 검토했다.
- Lineage: Approved ref 뒤 W1, W2 순서이며 live work는 2개, Superseded는 0개다. W1/W2의 Implemented blob과 실제 merge source가 일치한다. D에 추가된 W3 `e0ac7f885de1bdf1cd90070cef7b24fa1383c26b`는 반복 장소명의 source-owned assigned evidence, cache canonicalization, v3 response/proof와 Shared parsing을 정렬하며 Kakao dispatcher, transport, timeout 또는 natural-drain source는 바꾸지 않는다. 그 뒤 Web runtime-style W2 `3a3e961030cca8cc02b5170b251aaa7f86a56bf9`와 Native runtime-style W3 `caaba5ea122b6d46e9b5a05501f5eb5544d53ac4`는 각각 Web/Native map source와 test만 변경해 Kakao lifecycle 및 response/proof 경계와 경로 교집합이 없다.
- Contract: Approved spec, W1/W2 work item, ADR0005/0016/0020, backend surface, current-state와 deadline/cancellation/cleanup/destruction/cache 경계를 대조했다.

## Findings

- PR #657의 첫 Codex 검토 P1은 타당했다. 직전 `pnpm run verify`의 Backend 결과를 `harness:full`이 `UP-TO-DATE`로 재사용해 no-marker closure의 독립 actual Backend aggregate 근거가 부족했다. 최신 D에서 verify 전 clean과 full 전 두 번째 clean을 각각 수행했고 두 명령 모두 Gradle 5개 작업이 실제 실행된 것을 확인해 해소했다.
- Aggregate verifier `codex.pinpop-verifier.kakao-closure`는 2026-09-09T03:27:59Z에 Pass했고 distinct reviewer `codex.pinpop-reviewer.kakao-closure`는 2026-09-09T03:31:03Z에 Pass했다. 미해결 P1/P2/P3는 0/0/0이다.

## Spec Conformance

- AC1-AC4: predecessor의 좁은 supersession과 source 경계, pre-dispatch call0, natural drain, result fence, exactly-once terminal과 같은 monotonic absolute-deadline `120/10/25/5/4/1초` 계약이 구현·테스트·문서에 일치한다.
- AC5-AC7: whole-exchange header/body/parse deadline, 128 KiB cap, timer/interrupt/typed failure, primary-secondary cleanup과 terminal-before-release/future 계약이 actual W1 및 latest Backend aggregate에서 통과했다.
- AC8-AC12: MISS_WON/HIT 요청별 Kakao lifecycle, v1/v2 projection과 proof parity, close/destruction/residual, noncooperative 진단 경계, metric/privacy/network 경계를 유지한다. Intervening W3의 assigned evidence/cache/v3/Shared 변경은 AC8/AC9/AC12의 cache HIT, response/proof parity와 privacy 경계에 인접하지만 최신 repository aggregate가 양쪽 계약의 공존을 통과했다.
- AC13: W2 current-state 문단은 실제 W1 timing, drain, body guard, cleanup, cache/default/cap과 live 비주장 경계를 정확히 기록한다. W3는 해당 Kakao lifecycle 문단을 수정하지 않았다.
- AC14: exact D의 `pnpm run verify`와 두 번째 clean 뒤 guarded actual `pnpm run harness:full`이 각각 Backend를 실제 실행해 Pass했고 aggregate verifier와 distinct reviewer가 AC1-AC14 및 P1-P3를 Pass했다. Closure artifact는 application source-free다.

## Verification Gaps

- 승인 target + verified live Work actual union 및 최신 candidate의 필수 통합 검사: W1 backend/test 25개 경로와 W2 current-state 1개 경로를 latest D에서 repository aggregate로 검증했다. `pnpm run verify`와 identity guard 전후의 guarded `pnpm run harness:full` 두 필수 명령이 Pass했다.
- No-marker Approved 또는 explicit `harness:full` 의무와 실제 실행/미실행 범위: clean 뒤 `pnpm run verify`는 12m12s 동안 Backend 322 suites/2191 tests/skipped0/failures0/errors0과 Gradle 5개 작업의 actual 실행으로 통과했다. 이어 두 번째 `./gradlew clean`을 수행한 뒤 actual `harness:full`은 36m59s 동안 policy 452, design-system 25, Shared 819, Web 548, Native 1026, Backend 322 suites/2191 tests/skipped0/failures0/errors0을 통과했고 Gradle 5개 작업이 모두 executed여서 직전 결과를 재사용하지 않았다. Live Kakao/provider/credential/deploy/migration은 실행하지 않았다.
- Final local/CI `harness:check`의 fresh 실행 및 local/CI command count/duration: 이 완료된 Reviewed candidate를 commit한 뒤 fresh local 1회와 PR CI를 실행한다. Preparation receipt를 재사용하지 않으며 실패하면 closure를 완료로 보지 않는다.

## Residual Risk

- Live Kakao `500` 재현 해결, remote socket 즉시 회수, production throughput/SLO와 `DRAINING`은 검증하거나 주장하지 않는다.
- 향후 live/provider 검증은 별도 Approved high-risk execution record와 human approval이 필요하다.
