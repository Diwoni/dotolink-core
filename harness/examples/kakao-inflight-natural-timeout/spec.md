# Spec: Kakao in-flight 강제 취소 의존 제거와 cancellation 500 복구

Status: Reviewed
Change class: contract

Approval: Approved
Approved by: diwoni
Approved at: 2026-09-08T08:33:06Z
Approval reference: Owner/domain assignee diwoni가 Codex task(번호 생략)에서 전송 전 취소, in-flight 자연 종료, 4초 timeout, blocking send, CANCEL_JOIN_BOUND/정리 지연 500 제거, 공통 finally와 CANCELLED 분류의 일곱 항목을 확인하며 "고려한거면 오케이. spec PR 올리면 돼."라고 최초 승인했다 (2026-09-08T08:00:20Z 기록, 최초 Ready spec SHA-256 255068ee069468695cbe544809d8d276f993b3b675d5fbf32435fa852a1f4be3). 이후 PR #630의 세 보완점인 Place & Event Data의 candidate/proof 채택 경계 검토, service test FQCN 수정, 활성 liveness R5의 running-cancellation 계약 대체와 과거 evidence 보존을 설명받고 "그럼 수정해. 그리고 관련 테스트 또 제거할거있는지 확인 한번하고"라고 해당 수정을 승인했다 (2026-09-08T08:33:06Z 기록). 이 revision은 그 보완과 이미 승인된 R2/R5/R8/R12에 대한 W1 테스트 교체·보존 목록을 구체화하며 일곱 설계 항목, production path와 Planned Work 두 개의 분해는 유지한다. 기존 W1 검증 명령에 이미 포함된 ProviderConcurrencyProtocolAdapterTest의 dispatcher fixture 보정을 위해 누락된 exact test path 하나를 Path scope에 추가한다. 최초 Ready digest는 과거 승인 근거이고 이 수정본의 digest로 재사용하지 않는다. 이 승인은 artifact-only initial spec PR이며 live provider/credential/deploy 실행을 포함하지 않는다.

Owner: diwoni
Related issue: https://github.com/asm-17/PinPop/issues/151
Created at: 2026-09-08T07:30:17Z
Feature slug: `kakao-inflight-natural-timeout`
Surfaces: backend, repository
Affected domains: ai-extraction, place-event-data, ops-observability
Implementation ref: caaba5ea122b6d46e9b5a05501f5eb5544d53ac4

Execution approval: Not required
Execution approved by: N/A
Execution approved at: N/A
Execution scope: N/A
Execution command: N/A

Review required: verifier+reviewer
Review result: Pass
Reviewed by: codex.pinpop-reviewer.kakao-closure
Reviewed at: 2026-09-09T03:31:03Z

## Intent

Source-context cache HIT 뒤 Kakao lookup 종료가 cancellation join timeout과 raw HTTP 500으로 바뀌는 경로를 제거한다. 아직 dispatch되지 않은 작업은 호출 없이 종료하고, 이미 dispatch된 호출은 자기 hard timeout으로 끝낸다. Future 완료를 worker 종료로 오인하지 않으며 실제 application 작업 종료 뒤 permit/lane을 반환한다.

이 변경은 #151 전체 성능 과제를 다시 구현하는 것이 아니라 기존 provider-scoped concurrency의 Kakao 종료 계약만 바꾸는 successor다. 최초 요청의 MISS와 재요청의 HIT 모두 동일한 Kakao lifecycle을 사용한다.

**Planning evidence**

- 문제 재현: [source-context cache HIT 뒤 cancellation join HTTP 500](https://github.com/asm-17/PinPop/issues/151#issuecomment-5574583363).
- 해결안 input: [Kakao in-flight 강제 취소 의존 제거](https://github.com/asm-17/PinPop/issues/151#issuecomment-5578948634).
- 요청에 적힌 #612는 조회 시 Shared Work 검사 routing 이슈이며 댓글이 없었다. 이 spec의 근거는 위 제목과 일치하는 #151의 두 댓글이다. #612 Harness 최적화는 포함하지 않는다.
- [PR #607](https://github.com/asm-17/PinPop/pull/607)의 조회 snapshot head는 `449aa6ee17a5b25f355b95950222cb4392544289`이다. Current-public/HMAC, Apify schema/preview, Gemini schema, 반복 evidence와 일반 pipeline log가 그 PR의 범위이고 Kakao cancellation algorithm은 명시적 제외다. 사용자 요청 순서는 이 feature의 spec/work/closure 완료 뒤 #607 후속 spec 작업이다. #607의 미병합 변경을 이번 선행 조건이나 구현 근거로 가져오지 않는다.
- Source inspection base: `625904a87395570b14717aa08b282d0a616e2dc2` (`origin/develop`). 이 base에는 service의 `CANCEL_JOIN_BOUND=5s`, task별 `awaitCancelledTask`와 finally 재호출이 있다. 댓글의 local `awaitCancelledTasks/6s` 실험과 구별한다. Dirty `test/provider-test` branch의 service-only cancel-all/shared-join 수정은 rejected experiment이며 재사용하지 않는다.
- Java 21.0.2의 합성 loopback planning probe: request timeout 400ms, headers/첫 byte 뒤 body 1200ms 지연에서 bare `HttpClient.send(...ofByteArray())`는 약 1243ms 뒤 Delivered였다. 같은 절대 deadline에 body subscriber exceptional completion과 해당 subscription cancel을 붙인 probe는 약 405ms에 `HttpTimeoutException`, 남은 timer queue 0이었다. 이는 설계 선택용 소표본 관측이며 candidate test Pass나 실제 Kakao latency 증거가 아니다. W1은 repository의 실제 bounded subscriber와 runtime JDK에서 재검증한다.
- [JDK 21 HttpClient](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpClient.html)와 [request timeout](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html#timeout(java.time.Duration))을 검토했다. 로컬 task 반환과 remote GET 취소/underlying socket 회수의 동시성은 보장으로 삼지 않는다. 일반 [CompletableFuture](https://docs.oracle.com/en/java/javase/22/docs/api/java.base/java/util/concurrent/CompletableFuture.html)의 cancelled future도 worker terminal 증거로 사용하지 않는다.

## Scope

- Service의 phase 종료용 cancel/join 중첩을 단일 natural-drain 경로로 바꾼다.
- Dispatcher의 queued/dequeued/pre-dispatch/dispatched/terminal 전이를 단일 소유권 규칙으로 정리한다.
- Kakao transport를 dispatcher virtual worker의 blocking send로 단순화하고 whole-exchange absolute hard timeout과 128 KiB byte cap을 함께 유지한다.
- Adapter interrupt를 typed cancellation/timeout으로 매핑한다.
- 두 call timeout 상수를 5초에서 4초로 맞추고 기존 phase 25초, request 120초와 local reserve 10초를 유지한다.
- Deterministic fake, 실제 dispatcher/coordinator, loopback HTTP, v1/v2 HTTP projection과 cache MISS/HIT 회귀를 추가한다.
- 구현 후 실제 종료 모델을 current-state에 기록한다.

## Non-goals

- `DRAINING`, reaper, circuit breaker, 분리된 response/drain admission 상태, 새 background lookup 또는 dispatcher 전체 삭제
- Coordinator algorithm, provider cap, request admission N8/Q8, A2/G2/K4, CALL_FIFO, worker 4, intent 80, local lane 2/process lane 16, request bucket 8 변경
- Cache key/digest/TTL/권한/retention, cache disable, HIT에서 Kakao 생략, user/session별 cache partition 변경
- #607의 current-public/HMAC/Apify/Gemini/evidence/general logging, #612의 Harness routing, Compose/dotenv, infra/workflow/deploy
- Kakao query/region/selection/ordinal 정책, proof schema, public enum/field/status 추가, Shared/Web/Native source 변경
- Retry, fallback, 추가 GET/page, provider quota·비용 cap 증가
- Historical Reviewed spec/benchmark/evidence rewrite, single-carrier liveness Work의 특별 aggregate waiver 승계
- Live provider, secret 접근, persistent DB/migration, 배포나 외부 상태 실행. 추후 live 확인은 별도 high-risk 승인 범위다.

## Requirements

- R1. 이 successor의 Approved snapshot이 develop에 merge되면 `place-resolution-provider-scoped-concurrency`의 R14/R15에서 Kakao running worker의 ordinary cancellation 전파·join 방식만 아래 lifecycle로 대체한다. R7/R10-R13/R17-R20의 admission/permit/call/fairness/privacy 불변식은 유지한다. 아직 Approved이며 Work가 Implemented인 `kakao-lookup-dispatcher-single-carrier-liveness`의 R5 및 AC4 중 ordinary running-cancellation의 interrupt 전파·기존 동작 보존 요구도 이 successor의 R2-R13/AC2-AC10으로 명시적으로 대체한다. 해당 predecessor의 R2/R3/AC1/AC2의 ReentrantLock, 재진입·lock order와 single-carrier liveness, R4/AC3의 caps/FIFO/ordinal 및 R5/AC4의 queued/pre-dispatch call0, exactly-once release, 실제 shutdown residual0, five-second close bound와 closed telemetry 보장은 유지한다. `region-grounded-place-candidate-resolution` R15의 Kakao 5초 상한은 4초로 좁히며 phase25초 안에 natural drain을 포함한다. R2-R3의 신규 dispatch cutoff를 별도로 도입하고 phase 뒤 추가5초 join은 허용하지 않는다. `gemini-place-context-and-source-annotation-v2`의 cache/proof/response-v3 계약은 유지한다. 이 명시적 대체는 후속 W1의 계약 권위이며 과거 exact work snapshot에 소급 적용하지 않는다. 기존 spec/work/evidence의 상태나 bytes를 수정하지 않고 새 spec에 이 차이를 고정한다.
- R2. 모든 시간은 같은 monotonic clock의 absolute deadline이다. `Trequest`는 기존 admission-inclusive request deadline, `TphaseStart`는 Kakao phase 진입 시각이다. `Tdecision=min(TphaseStart+25s,Trequest-10s)`. `TdispatchCutoff=Tdecision-5s`를 별도의 신규 호출 마감으로 둔다. `now>=TdispatchCutoff` 또는 cancellation이면 신규 submit/dequeue admission/dispatch callback은 0이다. Phase 진입 시 남은 기간이 5초 이하면 call0으로 종료한다. Queue 대기 뒤 actual dispatch 직전에 같은 clock으로 `Tcall=min(now+4s,Tdecision-1s)`를 한 번 고정한다. Pre-dispatch eligibility와 dispatched exchange deadline은 다른 값이며 시작한 호출을 TdispatchCutoff에서 취소/timeout시키지 않는다. CallBudget은 Tcall-now다. Budget이 0 이하면 provider ordinal/call을 소비하지 않는다. Header/body/parse/cleanup에서 4초 timer를 다시 시작하지 않는다. Service/dispatcher가 전달한 absolute Tdecision과 같은 monotonic clock을 adapter가 사용해 최종 Tcall을 고정하고, transport의 deadline-aware overload로 동일 Tcall과 clock을 전달한다. KakaoHttpTransport와 loopback wrapper는 이 값을 그대로 전달하며 transport entry에서 now+relative timeout으로 재생성하지 않는다. 기존 three-argument PlaceLookupCommand caller는 adapter 진입 때 상대 budget을 최초 absolute deadline으로 고정하는 compatibility 경로만 사용하고, production dispatcher는 항상 absolute 경로를 사용한다. 기존 two-argument transport caller는 그 진입 시 request.timeout 또는 기존 fallback3s로 deadline을 한 번 만들며, 실제 default transport와 loopback wrapper는 absolute overload를 명시적으로 구현한다. Stateless legacy fake의 overload compatibility는 absolute remaining이 0 이하면 typed timeout, 그 외 same relative timeout으로 단 한 번 delegate하되 production hard-bound 증거로 쓰지 않는다.
- R3. `ceil(10/2)*4s+5s<=25s`를 nominal uncontended budget 검사로 고정한다. 5초는 마지막 dispatch부터 natural call 최대4초와 terminalization 최소1초를 위한 여유이며 global K4 경쟁이나 다른 request 때문에 열 개를 모두 실행할 수 있다는 보장은 아니다. Saturation에서 queue wait도 phase budget을 소비하며 끝내 시작하지 못한 eligible place는 R8에 따라 투영한다. Cutoff 이후 미제출/queued eligible place는 phase budget exhaustion으로 투영한다. Cutoff 전에 dispatch된 결과는 Tdecision 전 terminal이면 채택 가능하다. 이 conservative 20초 nominal dispatch 창은 기존보다 좁아진 명시적 behavior 변경이며 call cap을 채우기 위해 phase나 request deadline을 연장하지 않는다.
- R4. Cancel과 dispatch는 dispatcher lifecycle lock 아래 선형화한다. Queue에서 제거 가능한 task는 pending/lane을 exactly once 반환하고 terminal future를 한 번 신호한다. 이미 dequeue됐으나 dispatch되지 않은 task는 worker의 공통 finalizer가 acquired 자원만 반환하며 transport/provider 진입 0, provider ordinal/call 0이다. Dispatch callback을 통과한 task는 call을 한 번 계수하며 반환·취소·timeout으로 그 호출 사실을 되돌리지 않는다. Result ordinal과 contiguous providerCallOrdinal은 분리한다. 기존 `PlaceLookup.lookup(command,beforeDispatch)`의 callback 경계를 actual adapter의 preflight 뒤 transport 진입 직전으로 맞춘다. ConfiguredKakaoPlaceLookup은 two-argument 호출을 delegate까지 전달하고 adapter는 validation/취소/남은 budget 검사를 모두 마친 뒤 callback을 한 번 호출한다. Callback 뒤 ordinary cancellation을 다시 검사해 ordinal만 소비하는 경로를 만들지 않는다. Dispatch commit과 TCP 전송/서버 수신 시각은 동일하다고 주장하지 않는다. Absolute Tdecision 전달은 내부 PlaceLookupCommand가 소유하고 기존 three-argument caller 호환성을 유지한다.
- R5. Dispatch 뒤 ordinary phase/request cancellation은 결과 채택을 닫는 신호다. 해당 worker를 interrupt하거나 future.cancel(true), HTTP exchange.cancel(true), shared HttpClient shutdown으로 정리하지 않는다. In-flight 호출은 R2의 자신의 timeout으로 종료한다. 이미 취소/만료된 request의 다른 작업을 refill하지 않으며 A/G나 다른 요청에는 cancel을 전파하지 않는다. Worker의 interrupt 상태가 이미 외부에서 설정된 경우는 adapter가 typed CANCELLED로 반환하고 상태를 복원한다.
- R6. Submit이 queue에 publication한 뒤 handle을 caller에게 반환하기 전 observer/snapshot이 실패해도 accepted task를 caller의 active 목록 밖에 남기지 않는다. Accepted publication 뒤에는 primary failure를 기록한 owned handle을 반드시 반환하여 caller가 drain 책임을 갖게 하되 future 완료는 실제 finalizer 종료 뒤에만 신호하고, 그 전 실패만 자원/queue rollback 후 throw할 수 있다. Accepted handoff마다 하나의 terminalizer가 queue membership, acquired stage lease, started execution counter, logical lane, worker association, future signal을 소유한다. Permit 이전 예외, grant 이후 execution 증가 이전 예외, observer exception, provider exception, 정상·취소·timeout·shutdown 모두 획득한 자원만 exactly once 정리한다. Active counter를 증가하지 않은 경로에서 감소하지 않는다. Terminal result/cause 고정 → 실제 adapter/worker call body 종료 → stage complete/close 및 execution/lane/snapshot 정리 → future 완료 순서를 유지한다. Service가 완료 future를 받으면 정상 경로의 자원 정리는 이미 끝나 있어야 한다.
- R7. Terminal 관측 실패나 cleanup 실패가 원래 failure를 덮거나 future 신호를 생략하지 않는다. Primary failure를 보존하고 추가 cleanup failure를 secondary 내부 evidence로 구분한다. Raw throwable/message/payload는 telemetry에 보내지 않는다. Remaining cleanup은 독립 finally로 시도하되 실제 반환되지 않은 permit/lane을 0으로 조작하지 않는다. Accounting drift와 programmer invariant violation은 sanitized internal error 후보로 남으며 blanket IllegalStateException catch로 typed success를 만들지 않는다.
- R8. 결과 채택과 task drain을 구분하되 별도의 response-first admission 상태는 만들지 않는다. Handoff는 lifecycle lock 아래 validated result의 terminal 시각을 기록한다. `terminalAt<Tdecision`이고 request cancellation fence보다 앞선 결과만 채택한다. Exact deadline과 동시이면 timeout이 이기며 늦은 성공/문서/후보는 응답과 proof에 추가하지 않는다. Service thread가 늦게 깨어났다는 이유로 deadline 전 terminal을 잃지 않고, deadline 뒤 isDone 검사로 late success를 살리지 않는다. Result는 기존 ordinal 순서로 반환한다.
- R9. Service는 종료 원인과 첫 관측 시각을 한 번 고정하고 공통 finally에서 queued/pre-dispatch stop과 남은 정상 handoff drain을 한 번 수행한다. Natural drain의 절대 상한은 `Tdrain=Tdecision`이고 early cancellation/interrupt이면 `min(Tdecision,TfirstCancellationObserved+5s)`로만 좁힌다. 각 task나 finally 재진입에서 새 deadline을 만들지 않으며 공유되는 남은 시간으로 모든 active task를 함께 기다린다. InterruptedException 때문에 cleanup을 건너뛰거나 budget을 재시작하지 않고 완료 후 interrupt를 복원한다. `CANCEL_JOIN_BOUND`와 `awaitCancelledTask(s)`는 제거한다. 정상 owned task/cleanup이 모두 끝난 뒤에만 `completeRequest`, request residual 검증과 admission close를 수행한다.
- R10. Default transport는 blocking `HttpClient.send`를 기존 dispatcher virtual worker에서 직접 실행한다. `HttpRequest.timeout`만으로 body 완료가 bounded하다고 가정하지 않는다. 기존 bounded BodySubscriber는 adapter에서 전달받은 동일 absolute Tcall까지의 남은 시간에 body timeout을 건다. Timeout에서는 body future를 HttpTimeoutException으로 exactly once exceptional-complete하고 해당 subscription을 취소한다. 아직 subscription이 없으면 이후 onSubscribe가 즉시 취소된다. Header가 늦게 오거나 body가 천천히 한 byte씩 와도 deadline을 연장하지 않는다. send 반환/throw를 실제 application transport terminal로 삼으며 body future 완료만으로 stage permit을 반환하지 않는다.
- R11. Body deadline scheduler는 bootstrap이 소유·주입하는 single daemon platform thread 하나다. Deadline callback은 body completion/subscription 정리만 하고 provider I/O, worker interrupt, blocking join이나 request/user payload 보관을 하지 않는다. 등록된 active timer는 production K4 이내, exchange당 하나이고 done/cancel/error마다 제거한다. Cancelled delayed task는 queue에서 즉시 제거한다. Scheduler 거부/닫힘은 해당 call의 실패로 수렴하며 무한 timeout으로 fallback하지 않는다. Bootstrap 파괴 순서는 새 dispatch 차단 → dispatcher natural drain → transport/client close → timer shutdown이다. Future completion의 synchronous callback이나 subscription.cancel이 단일 timer thread를 막아 다른 최대 네 호출의 deadline을 지연시키지 않는지 실제 JDK/subscriber composition으로 검증한다. 이 검증 실패를 새 executor나 unbounded callback queue로 우회하지 않고 replan한다. Close는 idempotent하며 worker/coordinator/timer 잔존을 검증한다. Worker runtime에 이 새 scheduler/dispatcher를 만들지 않는다.
- R12. Transport는 redirect NEVER, credential host 경계, declared/streamed 128 KiB 상한, strict body/protocol error, no retry를 유지한다. Header delay, missing/negative/malformed Content-Length, cap/cap+1, stalled body, trickle body, error body도 검증한다. Subscription terminal와 timer/onNext/onComplete 경합에서 late bytes를 buffer에 추가하거나 future를 두 번 완료하지 않는다. HttpTimeoutException은 TIMED_OUT/KAKAO_TIMED_OUT/retryable=true, InterruptedException은 CANCELLED/KAKAO_TIMED_OUT/retryable=true이며 worker interrupt를 복원한다. Blocking send가 subscriber exception을 IOException/CompletionException cause로 감쌀 수 있으므로 transport는 원인 chain에서 기존 closed timeout/oversize/protocol/interrupt family만 unwrap한다. Unknown IOException을 임의로 retryable timeout으로 바꾸지 않는다. TLS/protocol/malformed와 다른 기존 failure 분류는 유지한다.
- R13. Dispatcher close는 closed fence를 먼저 세워 신규 dispatch를 차단하고 queue를 제거한다. Idle worker를 queue.take에서 깨우기 위한 interrupt는 허용하되 이미 dispatch된 worker에는 shutdown drain을 위해서도 interrupt를 의존하지 않는다. Worker당 join 상한을 새로 주지 않고 기존 close 전체 5초를 공유한다. 자연 call terminal 뒤 worker 종료, 최종 dispatcher worker residual 0을 확인한다. Transport의 lifecycle close에서만 owned shared client를 종료하며 개별 request에는 close API를 노출하지 않는다. 기존 coordinator.close는 active stage owner를 interrupt할 수 있으므로 bootstrap dependency로 dispatcher drain이 coordinator close보다 먼저 끝나도록 보장한다. Direct coordinator-first/외부 interrupt 진단은 typed cancellation/interrupt 복원과 truthful residual을 검증하며 no-interrupt 정상 shutdown 성공으로 기록하지 않는다.
- R14. Real default adapter/transport가 hard bound를 지키는 것이 기본안의 전제다. 의도적으로 hard bound를 무시하는 fake는 test-owned child process와 명시적 release latch로 격리해 bound 초과 시 permit/lane이 살아 있다는 사실과 새 dispatch 증가가 없음을 관측한다. 단순 모델이 비협조적인 transport를 강제로 종료할 수 있다고 주장하지 않는다. 실제 bounded transport/dispatcher composition에서 미수렴이 재현되면 W1 merge를 차단하고 fresh material replan으로 response/drain 분리와 DRAINING의 필요·권한·scope를 먼저 승인받는다. Timer signal만 보고 task가 끝났다고 하거나 이 spec에 reaper/fallback을 조용히 추가하지 않는다.
- R15. Cache는 매 요청의 current acquisition/cleanup/authorization 뒤 exact Caption+extraction contract로 조회하며 HIT면 Gemini만 생략한다. MISS_WON/HIT 연속 및 동시 distinct request에서 Kakao admission, call count, cancellation과 proof의 생명주기는 요청별로 독립적이어야 한다. 현재 anonymous endpoint의 Cookie/Authorization 거부를 유지한다. 로그인·익명 구분을 테스트하기 위해 endpoint에 인증 허용을 새로 넣지 않으며, credential 없는 서로 다른 browser/session/request를 application seam으로 검증하고 인증 header는 기존 400/provider0 회귀로 검증한다.
- R16. Production metric name/tag/value schema와 ProviderConcurrencyObservationPort는 유지한다. Queued/dequeued/permit/dispatched/worker-terminal/future-terminal/lane-released race는 기존 TaskLifecycleObserver를 보완한 test-only recorder에서 순서와 횟수를 관측한다. Recorder는 numeric fixture ordinal/enum만 사용하며 production sink는 no-op이다. Existing production aggregate counters와 실제 fake/loopback 호출 수를 독립 비교한다. 이번 feature는 일반 pipeline log, 새 metric, request/URL/hash/user/provider ID tag를 추가하지 않는다.
- R17. 구현 전 W1에서 최신 trusted base 및 열려 있는 work/PR의 writer를 다시 확인한다. 이미 merge된 single-carrier liveness 소스의 ReentrantLock 및 fresh-child regression은 보존한다. 그 활성 spec/work/evidence를 reset하거나 closure하지 않는다. #607, concurrency sensitivity와 current-state writer가 겹치면 현재 work에 상대의 patch를 섞지 않고 merge 순서를 정하고 최신 base에서 재검증한다. 범위/AC/timeout/port/새 surface가 바뀌면 material reapproval이다.

## API / Data / UI Contract

- Backend API: 기존 v1 endpoint의 response v2와 v2 endpoint의 response v3 schema/field/HTTP mapping을 보존한다. Expected Kakao timeout은 아래 기존 typed HTTP 200 body이며 controller의 모든 internal error를 200으로 바꾸지 않는다. Request decode/servlet timeout 및 unexpected serialization/internal invariant 문제의 기존 sanitized 500은 유지한다.
- Persistence / migration: 없음. Caption/cache row/proof 저장 정책과 Apify mandatory cleanup은 unchanged.
- Shared types: 없음. 새 cancellation/DRAINING enum을 wire에 추가하지 않는다.
- Web UI: 없음. 기존 typed status/재시도 가능성으로 표시한다.
- Native UI: 없음. 기존 parser/상태 projection을 유지한다.
- Security / privacy: default-off/network-deny와 credential boundary 유지. Private content, query, body, provider ID, URL, Caption, prompt, secret, exception text를 신규 log/metric/report에 넣지 않는다.
- Observability: 기존 production aggregate만 사용하고 전이 상세는 synthetic test evidence다. Transport terminal은 application call 종료이며 remote 처리 중단이나 socket 회수 시점을 보장하지 않는다.

| 조건 | Per-place projection | Root와 HTTP |
| --- | --- | --- |
| Phase 내 정상 terminal | 기존 SINGLE_CANDIDATE/AMBIGUOUS/NO_CANDIDATE 등 | 기존 aggregate decision |
| Dispatch cutoff/phase 만료, 아직 전체 request 유효, eligible이지만 미dispatch | 기존 TIMED_OUT/KAKAO_TIMED_OUT, retryable true; call0 | 정상 후보가 남으면 기존 PARTIAL; 모든 eligible lookup timeout이면 TIMED_OUT/KAKAO_TIMED_OUT; HTTP200 |
| Dispatch 후 call timeout 또는 decision fence 뒤 성공 | TIMED_OUT/KAKAO_TIMED_OUT, retryable true; 실제 call1 | 기존 partial/timeout root; HTTP200 |
| Whole request deadline/caller cancellation/owner-thread interrupt | 완료 전 미dispatch는 NOT_STARTED, dispatched 미완료는 TIMED_OUT; 이미 fence 전에 확정된 결과 보존 | TIMED_OUT/REQUEST_DEADLINE_EXCEEDED, retryable true; 반환 가능한 연결이면 HTTP200 |
| Source-ineligible / query too long | 기존 SOURCE_INCOMPLETE 또는 QUERY_TOO_LONG; call0 | 기존 source/query root 우선순위 |
| Lane/accounting drift 또는 programmer invariant | 정상 cleanup을 위장하지 않음 | 기존 sanitized internal 500 후보 |

Typed root에서 evidence/source-incomplete/query precedence와 saveProof 발급 조건은 기존 v1/v2 assemble 함수를 그대로 따른다. Timeout 후보나 late success로 proof·requiresSelection을 새로 만들지 않는다. Client disconnect 후 이미 끊긴 연결에 HTTP 응답 전달을 보장하지는 않는다.

## Domain Impact

Domain references:
- `docs/rules/domains/README.md`
- `docs/rules/domains/ai-extraction.md`
- `docs/rules/domains/place-event-data.md`
- `docs/rules/domains/ops-observability.md`

Handoff impact:
- ai-extraction -> place-event-data: `place-resolution-provider-scoped-concurrency/spec.md`의 Domain Impact에 정의된 place/evidence/provider-observation/order 전달 경계를 계승한다. R8/AC3는 validated Kakao result의 terminal 시각과 request cancellation fence로 응답 및 proof에 들어갈 candidate/observation 집합을 결정한다. 마감 전 terminal은 service wakeup 지연과 무관하게 보존하고 마감 정각·이후 또는 cancellation fence 이후 결과는 candidate와 proof 양쪽에서 제외한다. Source evidence, provider observation과 canonical claim을 구분하며 canonical 생성·merge·자동 승격, provider 저장/표시/결합 권리, provenance, identity/selection 정책과 proof schema는 바꾸지 않는다. Timeout/미조회는 장소 부재나 검증 완료로 해석하지 않는다. AC3/AC9에서 같은 accepted set의 candidate/proof parity와 기존 source/query root 우선순위를 검사한다.
- ai-extraction -> ops-observability: cancellation/timeout/task/permit residual의 기존 aggregate 의미를 유지하고 synthetic 전이와 actual call count로 정상 timeout이 raw500으로 덮이지 않고 실제 drain되는지 검증한다.
- place-event-data -> ops-observability: 기존 candidate count, stable ordinal과 lookup terminal aggregate만 전달한다. Deadline으로 제외된 observation을 canonical 판단·성공 후보로 세지 않으며 새 production metric/tag/raw payload는 추가하지 않는다. Ops는 채택 결과를 관측하고 candidate/identity 판단을 대신하지 않는다.

Deviations:
- None

No affected domain reason: N/A

CBT impact: Caption, Body, Visible Text와 coverage/omitted reason/provenance를 변경하지 않는다. HIT 재사용과 Kakao timeout을 source coverage 증거로 재해석하지 않는다.

## Domain Review

Assignments:
- ai-extraction: diwoni
- place-event-data: diwoni
- ops-observability: diwoni

Result: Pass
Evidence: Stable domain assignee diwoni의 최초 일곱 설계 항목 승인 (2026-09-08T08:00:20Z 기록)과 PR #630 리뷰의 구체적 경계 분석을 확인한 뒤 내린 수정 승인 "그럼 수정해. 그리고 관련 테스트 또 제거할거있는지 확인 한번하고" (2026-09-08T08:33:06Z 기록)를 함께 근거로 한다. AI Extraction은 candidate/evidence/cache 권한과 typed partial/timeout을 유지한다. Place & Event Data는 R8/AC3/AC9가 deadline 경합에서 응답/proof의 validated candidate/observation 채택 집합을 바꾸므로 affected domain이며, predecessor의 ai-extraction -> place-event-data handoff를 이어 받아 정확한 terminal fence와 양쪽 projection의 동일성을 검토한다. Provider observation은 canonical claim으로 승격되지 않고 기존 identity, provenance, source coverage와 license 경계를 유지한다. Ops & Observability는 실제 task/permit/lane drain과 기존 closed aggregate만 관측한다. 상세 전이는 synthetic test-only이며 private input/provider payload나 새 production log/metric schema를 추가하지 않는다. Assignments만으로 Pass를 추정하지 않으며 이 evidence는 설명된 domain 경계 보완에 대한 owner의 후속 승인에 결속한다. 구현·테스트 Pass는 주장하지 않는다.

## Implementation Plan

- Expected modules/files: W1의 exact source paths에서 service/dispatcher/adapter/transport/call constants와 bootstrap-owned body deadline helper를 atomic하게 변경한다. Unit/loopback/HTTP/cache/race/architecture test와 관련 direct test consumer를 함께 갱신한다. W1의 Test Migration Inventory가 superseded assertion 여덟 개와 reflective consumer, 5초 phase fixture의 교체·보존 범위를 고정한다. 이미 suite에 포함된 ProviderConcurrencyProtocolAdapterTest의 exact test path 누락도 보완하며 production path 확장은 없다. W2는 `docs/architecture/current-state.md`만 수정한다.
- Sequence: main-agent가 이 initial successor spec과 all-Planned Work snapshot을 준비한다. Human spec approval과 affected domain reviewer Pass 후 artifact-only spec PR을 develop에 먼저 merge한다. W1에서 먼저 negative/positive race fixture를 고정하고 production 경로를 바꿔 전체 회귀를 통과시킨 뒤 independent verifier/reviewer로 merge한다. W2는 W1 뒤 latest develop에서 current-state 사실만 갱신한다. 마지막 source-free closure가 모든 live work merge ref와 actual aggregate를 검증한다. 이 closure 완료 뒤 #607 후속 planning을 시작한다.
- Contract impact: public schema와 caps는 유지하되 per-call 상한 4초, 마지막5초의 신규 dispatch 금지, phase25초 안의 drain, late-result fence, ordinary dispatched cancellation 처리와 whole-body timeout ownership을 명시적으로 바꾼다. 단순 exception suppression이 아니다.
- Verification approach: W1은 실제 coordinator/dispatcher/transport를 쓰는 fake+loopback와 exact clock/latch race를 검증한다. Synthetic happy-path만으로 완료하지 않고 hostile subscriber/observer/exception 경로를 포함한다. Main-source 변화이므로 harness:check의 Backend aggregate를 유지하고 이전 liveness Work의 diagnostic waiver를 승계하지 않는다. W2 artifact/docs gate 뒤 closure에서 verify와 actual harness:full을 실행한다.
- Risks and rollback: 4초 제한이 느린 정상 provider를 timeout으로 바꿀 수 있어 fake latency 경계와 historical live calibration의 소표본 한계를 기록한다. Default-off를 유지한다. Source rollback은 W1을 부분적으로 되돌리지 않고 service/dispatcher/transport/constants/bootstrap를 한 atomic successor rollback scope로 처리한다. Call timeout이나 join 시간만 늘리지 않는다. Existing current-global-fail-fast 모드는 요청 동시성 완화용일 뿐 이 Kakao 버그의 해결/rollback 증거가 아니다. 외부 flag/deploy 변경은 이번 승인에 포함되지 않는다.
Read/overlap baseline: at 625904a8 single-carrier liveness Work는 develop에 Implemented 상태로 존재하며 source mutex patch가 이미 있다. 이 활성 predecessor를 Reviewed history로 간주하지 않는다. R1의 좁은 future-runtime supersession을 적용하되 기존 exact work diff/evidence와 미완료 closure 책임은 보존한다. 이번 PR/W1/W2가 그 work를 reset/Superseded 처리하거나 predecessor closure를 대신 완료하지 않으며 그 closure 완료를 W1의 새 dependency로 만들지 않는다. 후속 latest-base 검증은 R1의 명시적 대체 범위를 구분하여 obsolete running-interrupt assertion을 현재 요구사항으로 강제하지 않으며, 남은 liveness 보장과 해당 closure의 실제 aggregate gate를 유지한다. Concurrency sensitivity의 Planned test directory와 several current-state-only Planned writer가 존재하므로 W1/W2 시작 때 exact writer scan을 반복한다. 기존 benchmark 문서는 재생성하지 않는다. ProductionTransitionConformance의 현재 running-cancellation method inventory는 새 natural-drain 이름/의미와 함께 갱신한다. Source digest를 읽는 historical study output은 과거 기준이며 새 결과로 rewrite하지 않는다.

**Planning review**

P1 focus: hard timeout의 full-body 범위, deadline fence, accepted handoff terminal, original cause/cleanup 분리, 실제 terminal 전 permit 반환 금지.
P2 focus: K4 경쟁/짧은 remaining budget, auth-negative/cache isolation, subscriber/timer/shutdown race, v1/v2 typed projection.
P3 focus: historical/current baseline 구분, atomic rollback, current-state writer와 #607 후속 경계.
Revision planning: pinpop-planner:/root/kakao_planner가 PR #630의 domain/supersession/FQCN 보완을 위해 동일 W1 → W2 분해의 Implementation Plan을 다시 생성했다. Domain review는 owner의 후속 승인, 테스트 inventory는 기존 R2/R5/R8/R12의 교체·보존 계약에 결속하며 source 구현은 포함하지 않는다.
Prior planning review (수정 전 snapshot): Pass — pinpop-reviewer:/root/kakao_review, 2026-09-08T07:47:38Z. Source base 625904a87395570b14717aa08b282d0a616e2dc2에서 spec과 Planned Work 두 개를 검토했고 미해결 P1=0/P2=0/P3=0이다. 검토한 Draft spec SHA-256은 322f7633f8c2a41c3418199fefcd8c39ccb6b2b8ae6c020897a358b1f8225109이며 이후 변경은 Ready/Blocking decisions 전환, 이 review 사실 기록과 동일 의미의 canonical Markdown 형식 정리다. 이 계획 검토는 domain owner Pass, human approval, 구현 또는 Work/closure 테스트 증거가 아니다.

Revision planning review: Pass — pinpop-reviewer:/root/kakao_review, 2026-09-08T08:39:07Z. PR head 5e683052e89c20a5eaaa367f7a7b918436a75d79 위 수정본의 domain/supersession/FQCN, 테스트 교체8건과 유지할 회귀, exact direct-consumer scope 및 reflective13개 completeness를 독립 재검토했다. 미해결 P1=0/P2=0/P3=0이며 추가 test class 삭제 대상은 발견하지 못했다. 검토한 spec SHA-256은 461760c47cd524fe3f78eee3332558c02daf2d74a6d8de08219b43cdc29f7f0f, W1 SHA-256은 fcc924de563685a0dfdcc0146cefdaf651cfea6a262fc05607bb133957bb2d5f다. 이후 변경은 이 review 사실 기록뿐이며 과거 P1-P3=0을 이 revision의 결과로 재사용하지 않는다. Read-only 계획 검토이고 구현·테스트 Pass는 아니다. Main의 정적 audit는 기존 exact FQCN13개와 신규 예정1개, 기존 reflective13개 선언 일치 및 predecessor/source 무변경을 확인했다. 최종 spec phase gate는 이 기록을 commit한 candidate에서 실제 실행한다.

## Work Items

- `implement-kakao-natural-timeout`
- `record-kakao-natural-timeout-current-state`

## Acceptance Criteria

- [x] AC1: R1이 provider-scoped/region 및 활성 single-carrier liveness R5/AC4의 정확한 대체 범위를 고정하고, predecessor Implemented work/evidence와 closure 책임을 보존한다. 최신 writer scan과 기존 ReentrantLock/single-carrier regression을 보존하며 #607/#612/application UI/cache/auth 정책 diff는 0이다.
- [x] AC2: 실제 dispatcher/coordinator의 queued/dequeued/pre-grant/post-grant/pre-dispatch/post-dispatch cancel/deadline race에서 취소/deadline이 dispatch commit 전에 선형화되면 call0, contiguous dispatch ordinal, exact-once terminal, 음수 counter0, 최종 owned residual0을 검증한다.
- [x] AC3: Phase/request ordinary cancellation이 dispatched worker/exchange를 interrupt/cancel하지 않으며 late/exact-deadline 또는 cancellation fence 이후 성공은 응답 candidate와 proof 양쪽에 채택하지 않고 deadline 전 terminal은 service wakeup 지연에도 유지한다. AI Extraction -> Place & Event Data 경계의 accepted candidate/provider-observation 집합과 proof의 일치, stable ordinal 및 source/provider/canonical 구분을 검증한다. 다른 request에는 취소 영향0이다.
- [x] AC4: Tdecision/TdispatchCutoff/Tcall/Tdrain 수식과 4초/25초/120초/10초 reserve, nominal 10/2 budget을 고정한다. 정확한 cutoff 동시 commit은 call0이고 마지막 허용 commit의 call+teardown은 phase 내에 끝난다. 남은 phase가 5초 이하일 때 call0이며 cutoff 전 dispatch된 성공은 cutoff 후라도 decision 전 terminal이면 유지한다. Global K4 saturation에서는 호출 완수 보장 없이 bounded typed 결과로 끝나고 deadline 후 새 dispatch0이다.
- [x] AC5: 실제 blocking send의 stalled headers/body/trickle, declared/streamed cap/cap+1, malformed body/length와 timer races가 whole-exchange deadline 및 128 KiB 제한을 지킨다. Header/body timer reset0, cancelled timer queue 잔존0, active timer는 최대4개다.
- [x] AC6: InterruptedException은 CANCELLED/KAKAO_TIMED_OUT/retryable true로 매핑하고 interrupt 복원한다. 기존 TLS/protocol/status failure semantics와 redirect/credential/no-retry 경계를 보존한다.
- [x] AC7: Handle 반환 전 accepted publication failure, 여러 active task, observer throw, adapter throw, primary+secondary cleanup failure에서 future signal1, no double wait, no exception masking을 검증한다. 실제 미반환 자원을 0으로 조작하지 않는다.
- [x] AC8: actual service+dispatcher를 사용하는 MISS_WON 다음 HIT 요청을 반복해 raw500 없이 기존 typed response로 종료한다. 각 요청 acquisition/cleanup1, 첫 model1·HIT model0, 요청별 Kakao 호출과 독립 admission을 검증한다.
- [x] AC9: v1/v2 HTTP 경계에서 정상/partial/all-timeout/overall timeout과 기존 source/query 우선순위, proof/candidate parity 및 no-store를 검증한다. Anonymous credential-bearing 요청은 기존 400/provider0이다.
- [x] AC10: dispatcher close에서 shared5초 bound, idle wakeup/dispatched natural finish, close idempotency와 bootstrap 파괴 순서를 검증한다. Normal/cancel/shutdown owned task/future/lane/permit/request bucket/timer 잔존0이며 runtime worker4는 request residual에서 제외하고 shutdown residual에는 포함한다.
- [x] AC11: Noncooperative fake의 child-process 진단은 실제 task가 살아 있는 동안 자원 점유를 관측하고 강제 zero/성공 주장을 거부한다. 실제 default composition에서 같은 미수렴이면 W1을 차단하고 fresh reapproval로 돌아가는 기준이 문서화돼 있다.
- [x] AC12: 기존 생산 metric schema unchanged, synthetic state trace와 actual call/counter cross-check, hostile string privacy scan 및 network-deny를 통과한다.
- [x] AC13: W1 merge 이후 current-state에 실제 timing/drain/body guard/관측 경계와 live 미검증 사실을 기록한다.
- [x] AC14 (closure): 모든 live work가 trusted develop에 merge된 exact latest base에서 pnpm run verify, actual pnpm run harness:full, aggregate verifier와 distinct reviewer Pass를 기록한다. Closure는 application source-free이며 이번 spec/implementation을 live Kakao 해결 검증으로 확대하지 않는다.

## Verification Plan

- Spec 준비: `bash scripts/harness/validate-specs.sh`, `bash scripts/harness/validate-work-items.sh`, `pnpm run harness:quick`, `git diff --check`. Ready/Pending은 human approval 완료나 initial spec PR merge 권위가 아니다.
- Approved spec PR: `pnpm run harness:check`의 spec phase를 actual 실행한다. Approval metadata와 domain Pass가 없는 상태를 승인 완료로 보고하지 않는다.
- W1: 해당 Work의 exact class suite와 `pnpm run harness:check`. Fake clock/barrier로 deadline 직전/동시/직후를 고정하고 repetition 성공을 sleep 경과나 retry로 만들지 않는다. Wall time은 timeout failure guard이며 최종 frame/output을 bounded하게 남긴다.
- W2: `pnpm run harness:check`와 merged W1 source 대비 current-state 정합성 검토.
- Closure: `pnpm run verify`, `pnpm run harness:full`의 실제 모든 선택 검사 Pass. Work의 focused 결과나 과거 aggregate log를 재사용하지 않는다.
- Manual: synthetic trace의 independent counts, absence-of-network/credential evidence, actual comparison V와 candidate scope, P1-P3 review 및 follow-up boundary를 검토한다. Live URL을 넣어 재현하지 않는다.
- Hard-timeout probe/회귀 실패가 scope 변경을 요구하면 구현 gate를 멈춘다. Command fail/timeout/missing evidence는 Pass가 아니다.

## Verification Results

Result: Pass
Base ref: caaba5ea122b6d46e9b5a05501f5eb5544d53ac4

- Command: `pnpm run verify`
  - Result: Pass
- Command: `pnpm run harness:full`
  - Result: Pass

## Verification Review

Verdict: Pass

- AC1: Pass - Approved ref부터 D까지 spec bytes와 predecessor 경계가 유지되고 W1의 actual 25개 backend/test 경로는 승인 범위 안이다.
- AC2: Pass - pre-dispatch call0, contiguous ordinal, exactly-once terminal/accounting과 residual 검사가 W1 및 latest Backend aggregate에서 통과했다.
- AC3: Pass - dispatched 호출의 natural drain, cancellation/deadline fence와 candidate/proof 동시 배제 및 request 격리가 검증됐다.
- AC4: Pass - 같은 monotonic clock의 Tdecision/TdispatchCutoff/Tcall/Tdrain과 120/10/25/5/4/1초 계약이 구현·테스트·문서에서 일치한다.
- AC5: Pass - blocking send의 header/body/trickle deadline, 128 KiB cap, subscriber/timer 경합과 timer residual이 검증됐다.
- AC6: Pass - typed cancellation/timeout과 interrupt 복원, TLS/protocol/status/redirect/credential/no-retry 경계가 유지됐다.
- AC7: Pass - accepted publication과 failure/cleanup 경합에서 primary failure, terminal-before-release/future와 truthful residual을 보존한다.
- AC8: Pass - MISS_WON 뒤 HIT에서도 Gemini만 생략하고 요청별 Kakao lifecycle과 admission을 유지하며 raw 500 대신 typed 결과로 종료한다.
- AC9: Pass - v1/v2 HTTP projection, source/query 우선순위, candidate/proof parity, no-store와 anonymous credential 경계가 통과했다.
- AC10: Pass - dispatcher natural drain, shared 5초 close, reverse destruction과 정상/취소/shutdown residual 검사가 통과했다.
- AC11: Pass - noncooperative fake를 강제 zero나 production 성공으로 과장하지 않으며 default composition은 정상 수렴했다.
- AC12: Pass - production metric schema는 불변이고 test-only trace, actual counter, privacy와 network-deny 검사가 통과했다.
- AC13: Pass - W2 `current-state.md`는 W1의 timing, body guard, drain, cleanup, cache/default/cap과 live 비주장 경계를 정확히 기록한다.
- AC14: Pass - exact D에서 clean 뒤 `pnpm run verify`, 두 번째 clean 뒤 guarded actual `pnpm run harness:full`이 각각 Backend를 실제 실행해 Pass했다. Verifier `codex.pinpop-verifier.kakao-closure`의 2026-09-09T03:27:59Z Pass와 distinct reviewer `codex.pinpop-reviewer.kakao-closure`의 2026-09-09T03:31:03Z Pass를 결속했으며 P1/P2/P3는 0/0/0이다.

## Open Decisions

Blocking decisions: No

- Planner가 생성한 atomic W1 → current-state W2 → source-free closure 계획과 독립 P1-P3 검토를 반영했다. Human approval과 domain assignee Pass는 위 metadata에 기록했다. 이 initial spec PR의 develop merge 뒤 W1을 시작하며 work/closure implementation evidence는 canonical Pending으로 유지한다.
