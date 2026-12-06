# Review: PP-155 장소 해석 Provider별 process-wide 동시성 제어

Status: Complete
Result: Pass
Feature slug: `place-resolution-provider-scoped-concurrency`
Change class: high-risk
Reviewed by: codex.pinpop-reviewer
Reviewed at: 2026-08-23T05:50:49Z
Base ref: 29e4df781fc6157851c7fdc639046b55e74c2e85
Implementation ref: 29e4df781fc6157851c7fdc639046b55e74c2e85
Execution approval checked: Pending
Execution command checked: N/A

## Reviewed Scope

- Spec: `docs/specs/features/place-resolution-provider-scoped-concurrency/spec.md`
- Work items: `docs/specs/features/place-resolution-provider-scoped-concurrency/work-items/implement-provider-scoped-concurrency-and-benchmark.md`
- Diff: Approved `71e0bc29dd3ef04a4d47ccdaffdacd9a3e9aad0e` -> live Work merge/Implementation `29e4df781fc6157851c7fdc639046b55e74c2e85` -> committed source-free closure snapshot `793102337fc277096df37930f16b7d7d4a79b9d1`와 final verification/review metadata. Prior source implementation `49bcc2ff2185d7b010569a379384db4ecd7274d5`부터 production source, tests, benchmark artifact와 integrated architecture bytes의 drift는 0이다.

## Findings

- P0: 없음.
- P1: 없음.
- P2: 없음.
- P3: 없음.
- Unknown: 없음.
- Blocking finding 없음. 승인자 `diwoni`, verifier `codex.pinpop-verifier`, reviewer `codex.pinpop-reviewer`는 분리됐다.

## Spec Conformance

- Exact first-parent lineage는 Approved `71e0bc29dd3ef04a4d47ccdaffdacd9a3e9aad0e` -> single live Work merge/Implementation `29e4df781fc6157851c7fdc639046b55e74c2e85`이며 work item은 `Merged`, frozen `Superseded` item은 없다. Prior completed implementation `49bcc2ff2185d7b010569a379384db4ecd7274d5`가 first-parent에 보존되고 evidence-refresh PR은 source/test/artifact를 변경하지 않았다.
- AC1-AC3: issue #151 profile `N8/Q8/A2/G2/K4/CALL_FIFO/request-local2`, rollback `N1/Q0/effective-K2`, shared `N8/Q8` admission, provider별 fair permit과 release-before-next-stage/no-hold-and-wait 경계가 승인 계약 및 evidence와 일치한다.
- AC4-AC6: Kakao local lane 2, process-wide call 4, FIFO80, exact four lifecycle workers, completion-first refill, stable result ordinal과 contiguous actual-dispatch provider-call ordinal 분리, cancellation/deadline/shutdown drain, public bytes와 per-request call/cost parity가 focused contract 및 production composition evidence로 닫혔다.
- AC7: API runtime의 singleton coordinator와 closed low-cardinality Micrometer binding이 기록됐고 raw URL/CBT/prompt/query/provider payload/credential/high-cardinality identity는 metric, log와 artifact에 0이다.
- AC8-AC9: canonical report는 MODEL `1080/36`, immutable runner `2/2`, representative witness subject `4/4`, adverse focused contract `13/13`, composition `5+20/50`, timing receipt `36/720`, transition/composition violation `0`과 `ACCEPT_AFTER`를 보존한다. Report SHA-256은 `f01a655f4030e43dfcd1ddabb68c091bf8d36015de2c3f2dc9b1f6016d0b36e8`이고 supplemental compressed wall timing은 production SLO, optimum 또는 quota evidence로 사용되지 않는다.
- AC10-AC11: closed mode parser와 repository default `provider-scoped`, rollback `current-global-fail-fast`, startup-before-network fail-closed, no numeric/dynamic tuning 및 approved scope가 유지된다. Live Provider, credential, paid cost, deploy, RabbitMQ business Worker/retry/DLQ와 non-loopback network activity는 0이다.
- AC12: canonical digest/Projected Evidence는 `docs/architecture/current-state.md` blob `64065bf2ffa17ac01d5899655594db512492f75d`와 projected SHA-256 `210dd682ecea15184694981bc56c16c4f319b715e0a6e419e90d6d695a7c2a09`에 exact binding됐다. Work verifier/reviewer와 aggregate verifier가 Pass했고 PR #294 late Bot P1은 malformed same-target evidence와 valid-target context refresh의 차이로 false-positive disposition 후 resolved됐으며 PR #295에는 open thread가 없다.

## Verification Gaps

- Blocking verification gap 없음.
- Reviewer는 요청된 read-only closure boundary에 따라 Backend/full/timing suite를 다시 실행하지 않았다. Production/test/artifact bytes가 prior independently verified Work와 exact하게 같고 aggregate verifier가 AC1-AC12, lineage, canonical digest/projected evidence 및 external-effect 0을 Pass한 근거를 재사용했다.
- Live Provider, production traffic, deploy와 multi-replica 환경은 실행하지 않았다. 이는 승인 범위의 의도된 제외이며 benchmark와 compressed timing을 production SLO, optimum, quota 적합성 또는 live-enable 승인으로 해석하지 않는다.

## Residual Risk

- Governor와 semaphore는 process-local이므로 replica 수가 늘면 fleet 전체 동시성은 replica별 cap의 합이 된다. Cross-replica capacity, adaptive/rate-limit/circuit-breaker와 distributed coordination은 별도 승인 대상이다.
- Fake/loopback workload의 상대 성능과 안전성은 실제 Provider latency, quota, scheduler/JIT 및 production traffic 분포를 대표하지 않는다. 불리한 cell과 non-claim을 유지하고 production enable/deploy 전 별도 승인과 운영 관측이 필요하다.
- Repository default는 `provider-scoped`지만 실제 rollout은 이 closure가 승인하지 않는다. 배포 전 회귀가 발견되면 `PINPOP_PROVIDER_CONCURRENCY_MODE=current-global-fail-fast`를 사용하는 forward fix가 rollback 경계다.
- RabbitMQ Worker, async API, retry/DLQ와 durable queue는 구현되지 않았으며 이를 도입하려면 별도 spec과 material approval이 필요하다.
