# Work Item: Kakao natural timeout과 exactly-once terminalization 구현

Status: Merged
Feature slug: `kakao-inflight-natural-timeout`
Work ID: `implement-kakao-natural-timeout`
Approved spec ref: 1d3a384e6990eb44a8e0b23eaa1f043af8a349f6
Surfaces: backend
Path scope: backend/src/main/java/com/pinpop/placeresolution/application/port/in/PlaceResolutionContract.java, backend/src/main/java/com/pinpop/placeresolution/application/port/out/lookup/PlaceLookup.java, backend/src/main/java/com/pinpop/placeresolution/application/port/out/lookup/PlaceLookupCommand.java, backend/src/main/java/com/pinpop/placeresolution/application/service/KakaoLookupDispatcher.java, backend/src/main/java/com/pinpop/placeresolution/application/service/PlaceCandidateResolutionService.java, backend/src/main/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoHttpTransport.java, backend/src/main/java/com/pinpop/placeresolution/infrastructure/kakao/JdkKakaoHttpTransport.java, backend/src/main/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoBodyDeadline.java, backend/src/main/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoPlaceLookupAdapter.java, backend/src/main/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoProtocol.java, backend/src/main/java/com/pinpop/placeresolution/bootstrap/ConfiguredKakaoPlaceLookup.java, backend/src/main/java/com/pinpop/placeresolution/bootstrap/PlaceResolutionBootstrapConfiguration.java, backend/src/test/java/com/pinpop/providerconcurrency/KakaoLookupDispatcherTest.java, backend/src/test/java/com/pinpop/providerconcurrency/ProviderConcurrencyLoopbackFixtureTest.java, backend/src/test/java/com/pinpop/providerconcurrency/BoundedProviderConcurrencyCoordinatorTest.java, backend/src/test/java/com/pinpop/placeresolution/application/PlaceCandidateResolutionServiceTest.java, backend/src/test/java/com/pinpop/placeresolution/application/service/PlaceCandidateResolutionV2ServiceTest.java, backend/src/test/java/com/pinpop/placeresolution/infrastructure/kakao/JdkKakaoHttpTransportTest.java, backend/src/test/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoBodyDeadlineTest.java, backend/src/test/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoPlaceLookupAdapterTest.java, backend/src/test/java/com/pinpop/placeresolution/infrastructure/kakao/KakaoStubServer.java, backend/src/test/java/com/pinpop/placeresolution/infrastructure/kakao/PlaceResolutionKakaoArchitectureTest.java, backend/src/test/java/com/pinpop/placeresolution/bootstrap/PlaceResolutionBootstrapConfigurationTest.java, backend/src/test/java/com/pinpop/placeresolution/bootstrap/TestKakaoNetworkConfiguration.java, backend/src/test/java/com/pinpop/placeresolution/bootstrap/LoopbackOnlyKakaoHttpTransport.java, backend/src/test/java/com/pinpop/placeresolution/api/PlaceResolutionHttpContractTest.java, backend/src/test/java/com/pinpop/placeresolution/api/PlaceResolutionV3HttpContractTest.java, backend/src/test/java/com/pinpop/placeresolution/api/PlaceResolutionCredentialBoundaryTest.java, backend/src/test/java/com/pinpop/placeresolution/concurrencystudy/ProductionTransitionConformance.java, backend/src/test/java/com/pinpop/placeresolution/concurrencystudy/ProviderConcurrencyProtocolAdapterTest.java
Acceptance criteria: AC1, AC2, AC3, AC4, AC5, AC6, AC7, AC8, AC9, AC10, AC11, AC12
Depends on: N/A
Owner: diwoni
Merged ref: 04a018205550d69c506d4926d8347ce3032c83c9
Verification base ref: 242aba996d6ce581f435049c6232c76c00e90ba7
Verification result: Pass
Verified by: codex.pinpop-verifier.kakao-w1
Verified at: 2026-09-08T14:22:03Z
Review result: Pass
Reviewed by: codex.pinpop-reviewer.kakao-w1
Reviewed at: 2026-09-08T14:32:14Z

## Scope

- Spec R1-R17의 lifecycle/transport/budget/typed projection을 하나의 atomic work로 구현한다.
- First: existing current candidate의 취소 race와 full-body timeout negative case를 latch/fake clock으로 고정한다. 그 뒤 service, dispatcher, call constants, adapter dispatch callback과 blocking transport를 함께 바꾼다. 실패하는 fixture만 별도 Work로 merge하지 않는다.
- Production Path scope의 두 신규/확장 내부 seam은 KakaoBodyDeadline과 PlaceLookupCommand다. Deadline helper는 bounded subscriber/timer 소유권만, command는 마지막 dispatch 직전 absolute budget 전달만 소유하며 cross-feature/public wire 계약을 추가하지 않는다. 기존 three-argument test caller의 호환성은 유지한다.
- ConfiguredKakaoPlaceLookup은 two-argument dispatch callback을 actual adapter까지 전달한다. Adapter의 validation/cancellation/budget 검사를 마친 뒤 transport 진입 바로 앞에서 call을 계수한다. Callback 뒤 ordinary cancellation을 재검사하여 call count만 올리고 GET을 생략하는 race를 만들지 않는다.
- ProductionTransitionConformance는 이번에 바뀐 running-cancellation fixture의 현재 method name/기대 contract reference만 갱신한다. ProviderConcurrencyProtocolAdapterTest는 이미 Verification Plan에 포함된 실제 dispatcher direct consumer이며, phase deadline5초가 새 dispatch cutoff에서 call0이 되는 fixture 설정만 고친다. 과거 benchmark result/digest/receipt와 concurrency study model/timing policy는 수정하지 않는다.
- Source-context cache는 기존 in-memory fake/outbound seam으로 MISS/HIT를 재현한다. HMAC/current-public, cache persistence, Gemini/Apify 구현, API controller/auth allowlist, frontend, providerconcurrency production source는 변경하지 않는다.
- KakaoHttpTransport의 absolute-deadline overload와 loopback wrapper는 동일 Tcall/clock을 전달한다. TdispatchCutoff와 Tcall을 구분하고 cutoff 전에 dispatch된 call이 cutoff에서 취소되지 않음을 검증한다. Adapter/dispatch callback에서 가짜 clock을 전진시켜 transport가 상대 timeout을 다시 시작하지 않는지 검사한다. Two-argument legacy fake 경로의 한계를 production hard-bound claim과 구분한다.
- New production lifecycle log/metric은 추가하지 않고 existing TaskLifecycleObserver의 test-owned synthetic trace와 기존 aggregate에 한정한다.

## Merge Safety

- 이 spec의 Approved/all-Planned snapshot이 develop에 merge된 뒤 latest develop에서 시작한다. Dirty provider-test patch와 #607 source/evidence를 가져오지 않는다.
- W1 전체가 함께 merge되어야 한다. Service만 cancel을 없애거나 transport만 send로 바꾸는 중간 상태는 배포 가능한 work가 아니다.
- Spec R1이 활성 single-carrier liveness R5/AC4 중 ordinary running-cancellation 보존 요구를 대체하는 권위다. Existing ReentrantLock/single-carrier regression과 caps/FIFO/completion-first refill은 유지한다. 아래 Test Migration Inventory에 따라 승인된 running-cancellation, 4초 call budget, typed interrupt와 terminal-time fence 기대만 교체하고 test 명칭·현재 conformance inventory를 함께 바로잡는다. 기존 Implemented work/evidence를 reset하거나 predecessor closure를 대신 완료하지 않으며 그 별도 closure를 W1의 새 dependency로 만들지 않는다.
- providerconcurrency의 coordinator/port/observation schema, benchmark model, live execution, 새 runtime setting이나 source path가 필요하면 scope를 확장하지 않고 material reapproval한다.
- 실제 default composition의 hard timeout 미수렴, body subscriber 경합/타이머 지연, early permit release 또는 unexplained residual은 merge blocker다. 의도적 비협조 fake 진단은 production success evidence가 아니다.
- Main source가 바뀌므로 ADR0016의 Backend aggregate가 적용된다. 기존 liveness Work의 focused/diagnostic-only 예외를 재사용하지 않는다.

**Test Migration Inventory**

Inspection base: `625904a87395570b14717aa08b282d0a616e2dc2`. 이 목록은 W1의 구현 계획이며 spec PR에서 test source를 수정하거나 실행 Pass를 주장하지 않는다. 기존 test class를 통째로 삭제하지 않는다. 아래의 superseded 기대를 제거할 때 동일 Work에 대응 successor assertion을 반드시 두며 skip/완화로 통과시키지 않는다.

| 현재 test/consumer | W1의 교체 또는 보존 계약 | AC |
| --- | --- | --- |
| `KakaoLookupDispatcherTest.runningCancellationInterruptsTheTransportAndDrainsTheLogicalLane` | Ordinary cancel 뒤 worker interrupt0/exchange cancel0, 자연 반환 또는 자체 timeout 전 future 미완료 및 lane/permit 점유, 실제 terminal 뒤 exactly-once 해제를 검증하는 parameterless test로 교체한다. | AC2, AC3, AC7 |
| `PlaceCandidateResolutionServiceTest.cancellationJoinsRunningLookupsWithoutWaitingForQueuedTasksThatNeverStarted`, `requestThreadInterruptStillJoinsLookupClosesSessionAndReturnsTypedTimeout` | Cancellation signal polling/interrupt 또는 고정5초 sleep에 의존하는 running fake를 deterministic terminal latch/자체 deadline fake로 교체한다. Request cancel/interrupt가 lookup worker로 전파되지 않음, queued call0, natural terminal 전 admission 유지, 이후 typed timeout·session close1·residual0와 request interrupt 복원을 검증한다. | AC2, AC3, AC7, AC10 |
| `PlaceCandidateResolutionServiceTest.overallExpiryDuringLookupJoinPreservesCompletedResultsAndSkipsUndispatchedWork`, `lookupPhaseDeadlineStopsLaterDispatchWithoutDiscardingAnEarlierCandidate` | 현재 fake는 clock을121초/26초로 넘긴 뒤 Delivered를 반환하면서 retained candidate1을 요구한다. 이 late-result 기대를 제거하고 terminal을 마감 직전/정각/직후로 고정한 세 경합으로 교체한다. 늦은 service wakeup에도 마감 전 결과는 유지하고 exact/late 결과는 candidate/proof 양쪽에서 제외한다. Undispatched call0와 root 우선순위는 유지한다. | AC3, AC4, AC9 |
| `PlaceCandidateResolutionServiceTest.providerCommandsReceiveTheExactApplicationBudgetCaps` | Kakao command5초 기대만4초로 바꾸고 acquisition110초/context15초 및 close1은 유지한다. Phase deadline과 call budget을 구분하고 injected clock으로 정확한 전달 값을 검사한다. | AC4 |
| `KakaoPlaceLookupAdapterTest.measuresTheQueryInUtf8AndCapsEachCallAtFiveSeconds` | Call cap 기대/이름을4초로 바꾼다. UTF-8 byte 경계와750ms short-budget 회귀는 유지하며 absolute deadline의 경과 시간을 고정 clock으로 검증한다. | AC4, AC5, AC12 |
| `KakaoPlaceLookupAdapterTest.treatsADispatchInterruptAndUnknownTransportFaultAsNonRetryableProtocolErrors` | 두 의미를 분리한다. Interrupt는 CANCELLED/KAKAO_TIMED_OUT/retryable=true와 interrupt 복원으로 교체하고 unknown transport fault의 non-retryable protocol 오류 기대는 그대로 검증한다. | AC6 |
| `ProductionTransitionConformance.FOCUSED_METHODS` | 옛 running-cancellation 이름을 위 successor parameterless method의 정확한 이름으로 교체한다. Reflection 실행과 source digest 연결을 유지하고 existing13개 inventory entry/requiredCount를 줄이거나 항목을 삭제하지 않는다. Current candidate suite가 실제 호출을 검증하며 historical report/digest는 rewrite하지 않는다. | AC1, AC3, AC12 |
| `KakaoLookupDispatcherTest`, `ProviderConcurrencyLoopbackFixtureTest`, `ProviderConcurrencyProtocolAdapterTest`의 actual dispatcher fixture | 기존 now+5초 deadline은 새 TdispatchCutoff에서 이미 마감이다. 정상 dispatch fixture는 별도 phase window와 call4초/absolute command를 주입하고, remaining<=5초 fixture는 의도적인 call0 negative로 둔다. Phase/call/await failure guard를 분리하며 protocol test의 actual call4/1, K4/local2, caps/FIFO 및13개 conformance completeness 기대를 보존한다. | AC1, AC2, AC4, AC12 |

보존 대상은 queued/pre-dispatch cancellation·ordinal, completion-first refill, fresh-child single-carrier liveness, body/header timeout·128KiB cap·TLS/status/unknown protocol·credential/redirect, 원래 failure 보존과 실제 residual 검사다. `BoundedProviderConcurrencyCoordinatorTest`의 Apify/Gemini owner shutdown interrupt는 Kakao ordinary cancellation과 다른 계약이므로 보존한다. `JdkKakaoHttpTransportTest.closeReleasesTheOwnedClientWithinABoundedGrace`의 client 종료와5초 grace는 dispatcher drain 뒤 lifecycle close 검사로 유지하고 ordinary request cancel에서 client close0을 별도로 검사한다. Live-calibration의 actual task terminal 계측 회귀, historical study/model/digest와 generic await/child-process failure guard도 유지한다. 전역5초→4초 치환이나 전체 cancellation suite 삭제를 하지 않는다. W1 시작 시 최신 base에서 이 목록과 method reference/timeout assertion을 재검색하고 새로운 source path/계약 변경이 필요하면 material reapproval한다.

## Verification Plan

- `./backend/gradlew -p backend test --tests com.pinpop.providerconcurrency.KakaoLookupDispatcherTest --tests com.pinpop.providerconcurrency.ProviderConcurrencyLoopbackFixtureTest --tests com.pinpop.providerconcurrency.BoundedProviderConcurrencyCoordinatorTest --tests com.pinpop.placeresolution.application.service.PlaceCandidateResolutionServiceTest --tests com.pinpop.placeresolution.application.service.PlaceCandidateResolutionV2ServiceTest --tests com.pinpop.placeresolution.infrastructure.kakao.JdkKakaoHttpTransportTest --tests com.pinpop.placeresolution.infrastructure.kakao.KakaoBodyDeadlineTest --tests com.pinpop.placeresolution.infrastructure.kakao.KakaoPlaceLookupAdapterTest --tests com.pinpop.placeresolution.infrastructure.kakao.PlaceResolutionKakaoArchitectureTest --tests com.pinpop.placeresolution.bootstrap.PlaceResolutionBootstrapConfigurationTest --tests com.pinpop.placeresolution.api.PlaceResolutionHttpContractTest --tests com.pinpop.placeresolution.api.PlaceResolutionV3HttpContractTest --tests com.pinpop.placeresolution.api.PlaceResolutionCredentialBoundaryTest --tests com.pinpop.placeresolution.concurrencystudy.ProviderConcurrencyProtocolAdapterTest --console=plain`
- `pnpm run harness:check`: current diff lifecycle/scope/secret와 actual Backend aggregate를 실행한다. Test iteration의 class subset Pass는 final aggregate를 대신하지 않는다.
- Selector audit: 모든 `--tests` 값은 실제 Java package/class 선언의 exact FQCN과 대조한다. 서비스 파일은 `application/PlaceCandidateResolutionServiceTest.java`에 있어도 package는 `application.service`다. 신규 KakaoBodyDeadlineTest는 W1에서 생성한 package/class로 확인한다. 위 Test Migration Inventory의 교체/보존 및 reflective method 실행을 완료한다.
- AC2-AC7: queued/dequeued/grant/start/dispatch/terminal/future/lane/reused-worker 경합을 actual event로 독립 집계한다. Submit publication 이후 handle 반환 전 관측 실패도 owned handle로 전달한다. Exact cutoff 동시 commit은 call0, exact result deadline 동시 도착은 timeout, pre-deadline terminal은 보존한다. Original+secondary failure, observer 예외, interrupt 반복을 검사한다.
- AC4/AC5: 무경합 10 calls/local2의 budget, 남은 phase<=5초의 call0, 마지막 허용 dispatch의4초 call+1초 teardown 및 N8/K4 saturation을 분리한다. Header stall, partial/slow body, body timeout wrapped exception, cap/cap+1, timer reject/cancel/late onSubscribe, timer callback 간 불간섭과 queue0을 검사한다. Missing required whole-body 검사나 shared timer head-of-line blocking을 성공으로 간주하지 않는다.
- AC8/AC9: 1 MISS_WON + 20 sequential HIT와 8 distinct request의 concurrent HIT를 same synthetic Caption으로 수행한다. Current acquisition/cleanup은 매회, model은 최초1/캐시HIT0, Kakao는 요청별 eligible calls를 수행하며 no raw500, no cross-request cancellation을 확인한다. 기존 anonymous credential rejection은 HTTP slice로 별도 보존한다.
- AC10/AC11: 정상/취소/shutdown zero residual과 실제 미종료 task의 nonzero ownership을 구분한다. 비협조 fake는 finite child-process bound와 release/child termination으로 테스트 resource를 회수하고 실제 supported composition이 같은 실패를 보이면 replan한다.
- AC12: existing network-deny/redirect/credential boundary, closed production metric parity 및 synthetic hostile-value privacy scan. URL/Caption/provider body/credential과 Throwable text는 test output에 쓰지 않는다.
- Exact `V=merge-base(D,HEAD)`와 current candidate에 결과를 결속하고 independent verifier와 distinct reviewer의 P1-P3 Pass를 기록한다. Evidence 뒤 source가 바뀌면 미병합 evidence commit을 재구성한다.

## Verification Results

Result: Pass

- Candidate: `c0a675bf6775abfdd2f06f4cc1996b39f55071c5`
- Command: exact W1 14-class Gradle suite from this work item's Verification Plan with `--rerun-tasks`
  - Result: Pass — main-agent current-candidate run completed in 17s.
- Command: changed five-class Gradle suite with `--rerun-tasks`
  - Result: Pass — main-agent run completed in 15s and independent verifier run completed in 14s.
- Command: `pnpm run harness:check`
  - Result: Pass — work-candidate lifecycle, scope, secret, spec and Backend aggregate completed successfully in 11m42s; `harness scoped passed`.
- Acceptance: AC1-AC12 Pass. The verifier confirmed natural cancellation, exact terminal/cancellation ordering, response/proof exclusion, whole-exchange and parse deadline enforcement, body cap and delayed-scheduler behavior, typed projection, cache isolation, shutdown residuals and privacy/observation boundaries.
- Findings: All four GitHub findings were valid and resolved: delayed service wake can no longer accept cancellation-before-terminal results; the no-argument live-calibration transport reflection seam is preserved; post-deadline subscriber error cannot beat timeout; parsing cannot return success at or after Tcall. Unresolved P1: 0, P2: 0, P3: 0.
- Residual risk: Live Kakao and remote socket reclamation remain intentionally outside this Work; evidence is deterministic/fake-clock plus local JDK loopback only.

## Review Results

Result: Pass

- Evidence: Exact comparison base `242aba996d6ce581f435049c6232c76c00e90ba7`, frozen source `c0a675bf6775abfdd2f06f4cc1996b39f55071c5` and verifier evidence `e9ea944b4c0b431d7da4bb6a1cab898830be90f9` were reviewed against Approved spec `1d3a384e6990eb44a8e0b23eaa1f043af8a349f6` and this W1 contract.
- Findings: The four PR findings were valid and are resolved by linearized terminal/cancellation ordering, preserved no-argument live-calibration reflection compatibility, absolute-deadline precedence over late subscriber errors and a post-parse Tcall check. Unresolved P1: 0, P2: 0, P3: 0.
- Scope and lifecycle: Approved backend/test paths only; source precedes verifier evidence and reviewer evidence; no API schema, persistence/migration, Shared/Web/Native, infra/deploy, credential, logging or metric drift.
- Test economy: The reviewer relied on the verifier's independent changed-five-class Pass and the existing exact W1/harness evidence, and intentionally ran no duplicate or broad test suite.
- Residual risk: Live Kakao behavior and remote socket reclamation remain intentionally outside W1 and are not merge blockers.
