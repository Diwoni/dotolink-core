# 파이프라인 고도화 — 코드 안내

작업 큐와 provider별 permit을 만든 뒤에 이어서 푼 문제들입니다. 문제마다 무엇이 잘못됐고, 왜 이 방법을 골랐고, 어느 코드를 보면 되는지 적었습니다.

1~3번은 Worker와 API를 여러 대로 늘리기 전에 무엇이 깨지는지 확인하고 고친 작업입니다. 지연을 고정한 가짜 업체 서버로 같은 부하를 조건마다 3회 이상 재고 중앙값을 적었습니다. 강제 종료 실험의 시간은 한 번씩 잰 값이고, 3번의 작업 수는 3회를 더한 값입니다. 4~6번은 서비스 코드에서 고친 문제입니다.

`*.excerpt.java`는 긴 클래스에서 해당 로직만 잘라 온 파일입니다.

## 1. Worker를 3대로 늘리자 외부 API 동시 호출도 3배가 됐다

**문제.** Worker 1·2·3대의 Gemini 최대 동시 호출이 4 → 8 → 12였습니다. permit을 JVM마다 따로 세고 있어서, 계정 한도 4가 Worker 수만큼 곱해졌습니다.

**선택.** 한도만큼 미리 만든 PostgreSQL 행을 슬롯으로 쓰고 `FOR UPDATE SKIP LOCKED`로 하나씩 잡습니다.

- 한도를 Worker 수로 나누면 배포 중 신·구 Worker가 겹칠 때 틀립니다. advisory lock은 호출하는 동안 DB 커넥션을 쥐고 있어야 합니다. 슬롯 행은 짧은 UPDATE 한 번으로 잡고 커넥션을 바로 돌려줍니다.
- 죽은 Worker의 슬롯은 lease 만료로 풀립니다. heartbeat 갱신이 늦으면 살아 있는 호출의 슬롯을 남이 가져갈 수 있어, 갱신 없이 `호출 기한 + 5초`를 한 번만 정합니다.
- 반납은 `holder` UUID가 맞을 때만 됩니다. 늦게 돌아온 Worker가 남의 슬롯을 풀지 못합니다.

**측정하고 고친 것.**

| | 처음 설계 | 고친 뒤 |
|---|---|---|
| lease를 요청 전체 기한 → 호출 하나의 기한으로 (강제 종료한 Worker의 슬롯이 풀리는 시간) | 123.8초 | 49.2초 |
| 같은 JVM의 대기자를 바로 깨우던 것 → JVM 안 FIFO, 오래 기다릴수록 자주 확인 (최장 대기) | 31.0초 | 10.8초 |

**결과.** Worker 3대에서도 최대 동시 호출 4, 한도 초과 82건 → 0건(100건 중), 실패 0/300.
대신 3대의 처리 시간은 64.5초에서 107.2초가 됐습니다. 100건 × 4초 ÷ 한도 4 = 100초라서, 이제 병목은 Worker 수가 아니라 계정 한도입니다.

| 코드 | 볼 곳 |
|---|---|
| [`JdbcSharedStagePermitStore`](shared-permit/JdbcSharedStagePermitStore.java) | 슬롯 획득·반납 SQL |
| [`SharedStagePermitGate`](shared-permit/SharedStagePermitGate.java) | 대기 순서(`firstInLine`), 확인 간격(`pauseAfterWaiting`), 실패한 반납 재시도(`drainOwed`) |
| [`SharedStagePermitCoordinator`](shared-permit/SharedStagePermitCoordinator.java) | JVM permit 뒤에 공유 슬롯을 붙이는 decorator, 슬롯을 쥔 채 기다리지 않게 하는 규칙 |
| [`V64`](shared-permit/V64__add_provider_stage_permits.sql) · [`V65`](shared-permit/V65__add_naver_local_provider_stage_permits.sql) · [`V66`](shared-permit/V66__add_kakao_provider_stage_permits.sql) | 슬롯 테이블과 제약 |
| [`SharedStagePermitGateTest`](tests/SharedStagePermitGateTest.java) · [`JdbcSharedStagePermitStoreIntegrationTest`](tests/JdbcSharedStagePermitStoreIntegrationTest.java) | 대기·반납 단위 테스트, PostgreSQL 통합 테스트 |

## 2. 접수가 몰리자 429 대신 500이 나갔다

**문제.** 접수 300건을 한꺼번에 보내면 한도를 넘은 요청이 429가 아니라 500을 받았습니다(API 1대 108건, 2대 166건). 접수 lock을 기다리는 트랜잭션이 DB 커넥션을 쥐고 있어, 커넥션 풀 5개가 먼저 바닥났습니다. lock이 없는 조회로 바꿔 같은 부하를 주면 모두 200이라 원인을 나눌 수 있었습니다.

**선택.** lock은 그대로 두고 줄 서는 방식을 바꿨습니다. 풀을 키우면 줄 선 요청이 쥐는 커넥션만 늘어납니다.

- API 한 대에서 접수 트랜잭션은 동시에 2건만 실행합니다. 나머지는 커넥션 없이 최대 1초 기다리고, 그래도 자리가 없으면 다시 보낼 수 있는 응답을 줍니다.
- 전체 한도가 이미 찼으면 lock을 잡기 전에 429로 답합니다. 이 확인은 거절에만 씁니다. 통과한 요청은 lock 안에서 다시 셉니다.

**결과.**

| | 수정 전 | 수정 후 |
|---|---|---|
| 500 응답 (API 1대 / 2대) | 108 / 166건 | 0 / 0건 |
| 한도가 찬 상태의 lock 획득 횟수 (API 1대 / 2대) | 299 / 293회 | 0 / 0회 |
| 한도가 찬 상태의 429 응답 p50 (API 2대) | 0.59초 | 0.38초 |

| 코드 | 볼 곳 |
|---|---|
| [`AdmissionBulkhead`](overload/AdmissionBulkhead.java) | 커넥션 밖에서 기다리는 공정 세마포어 |
| [`JdbcExtractionJobStore` 발췌](overload/JdbcExtractionJobStore.excerpt.java) | `admit` → lock 전 한도 확인 → lock → 재확인 순서, `globalCapacityReached` |
| [`AdmissionBulkheadTest`](tests/AdmissionBulkheadTest.java) · [`AdmissionOverloadIntegrationTest`](tests/AdmissionOverloadIntegrationTest.java) | 대기·반납, 과부하 통합 테스트 |

## 3. 종료하던 Worker가 마지막 결과를 기록하지 못했다

**문제.** SIGTERM 뒤 drain 예산 110초를 넘긴 작업 10건 중 7건의 결과를 그 Worker가 남기지 못했습니다. 작업을 interrupt하는 시점과 DB 커넥션 풀이 닫히는 시점이 같아서, 기록하던 커넥션까지 끊겼습니다. 사용자는 다른 Worker가 정리할 때까지 약 40초 더 "처리 중"을 봤습니다.

**선택.** 예산을 늘리지 않고 110초를 105초(대기)와 5초(기록)로 나눴습니다. interrupt하기 전에 취소 표시를 먼저 하고, 등록된 작업이 모두 빠진 뒤 종료를 알립니다.

**결과.** drain을 넘긴 작업을 멈추던 Worker가 직접 기록한 비율 3/10 → 11/11.

| 코드 | 볼 곳 |
|---|---|
| [`ExtractionJobQueueLifecycle`](worker-drain/ExtractionJobQueueLifecycle.java) | `stop`의 대기 → 취소 표시 → interrupt → 기록 대기 순서 |
| [`DrainingWorkerRunAdmission`](worker-drain/DrainingWorkerRunAdmission.java) | 종료 중 새 작업 차단, `cancelRunning` |
| [`ExtractionJobQueueLifecycleTest`](tests/ExtractionJobQueueLifecycleTest.java) | 종료 순서 테스트 |

## 4. 가상 스레드가 carrier를 붙잡아 서로 기다렸다

**문제.** 장소 검색 dispatcher가 `synchronized` 안에서 대기열 lock을 기다리면, 가상 스레드가 carrier를 놓지 않습니다(pinning). 대기열을 비워 줄 worker는 carrier를 얻지 못해 둘 다 멈춥니다. CPU가 적은 환경일수록 잘 드러납니다.

**선택.** 상태를 지키는 `synchronized`를 `ReentrantLock`으로 바꿨습니다. carrier 수를 늘리면 증상만 늦게 나타납니다. worker 수·대기열 크기·호출 순서는 그대로 두었습니다.

**확인.** carrier가 1개뿐인 JVM을 테스트 안에서 새로 띄워 제출 → 호출 → 완료 → 종료가 제한 시간 안에 끝나는지 봅니다.

| 코드 | 볼 곳 |
|---|---|
| [`KakaoLookupDispatcher`](admission/KakaoLookupDispatcher.java) | `lifecycleLock`을 잡고 푸는 구간 |
| [단일 carrier 테스트 발췌](tests/KakaoLookupDispatcherSingleCarrierTest.excerpt.java) | `-Djdk.virtualThreadScheduler.parallelism=1`로 자식 JVM 실행 |

## 5. 같은 게시글을 다시 요청하면 500, 그리고 본문에는 걸리지 않던 timeout

두 문제는 원인이 다릅니다.

**캐시 HIT의 500.** 캐시가 있으면 Gemini 단계를 건너뛰는데, coordinator는 "Gemini 다음이 Kakao"라는 순서를 지켜야 permit을 줍니다. 순서 위반 예외가 삼켜져 요청이 35초를 기다린 뒤 500이 났습니다. 순서 검사를 풀지 않고, 건너뛴 사실을 `recordStageBypass`로 기록하게 했습니다.

**본문 timeout.** "보낸 호출은 4초 안에 스스로 끝난다"를 전제로 강제 취소를 없애면서, 그 전제가 맞는지 먼저 쟀습니다. Java 21.0.2 `HttpRequest.timeout`은 응답 헤더까지만 적용돼, 400ms로 설정해도 본문이 늦으면 약 1,243ms 뒤 정상으로 돌아왔습니다. 본문을 받는 쪽에 같은 마감 시각의 타이머를 붙여 약 405ms에 끊기게 했습니다.

| 코드 | 볼 곳 |
|---|---|
| [`PlaceCandidateResolutionService` 발췌](kakao-timeout/PlaceCandidateResolutionService.excerpt.java) | 캐시 HIT에서 건너뛴 단계를 기록 |
| [`BoundedProviderConcurrencyCoordinator`](admission/BoundedProviderConcurrencyCoordinator.java) | `recordStageBypass`의 순서 검사 |
| [`KakaoBodyDeadline`](kakao-timeout/KakaoBodyDeadline.java) · [`JdkKakaoHttpTransport`](kakao-timeout/JdkKakaoHttpTransport.java) | 본문 마감 타이머, 크기 상한, 구독 취소 |
| [`KakaoBodyDeadlineTest`](tests/KakaoBodyDeadlineTest.java) | 마감·정리·남은 타이머 0 확인 |
| [spec](../harness/examples/kakao-inflight-natural-timeout/spec.md) | 강제 취소를 없앤 변경의 승인 문서 |

## 6. 공유가 409로 계속 실패했다

**문제.** 앱은 만료된 공유 자격을 지운 뒤 세대 번호 0으로 다시 요청하고, 서버에는 이전 세대가 남아 있어 409를 돌려줬습니다. 같은 요청이 반복되니 앱을 다시 켜도 풀리지 않았습니다.

**선택.** 앱은 마지막으로 확정된 세대를 기억하게 해 409가 나지 않게 했습니다. 앱을 업데이트하지 않은 사용자를 위해 서버에도 좁은 복구 경로를 뒀습니다. 살아 있는 자격이나 재전송 응답이 하나라도 있으면 복구하지 않습니다. 409의 종류가 지표에 남지 않던 것도 사유별 counter로 나눴습니다.

| 코드 | 볼 곳 |
|---|---|
| [세대 판정 발췌](share-grant/JdbcNativeExtractionAccessService.excerpt.java) | `reliefEligible` 조건, 모든 확인을 통과한 뒤에 지우는 순서 |
| [`ObservedNativeExtractionAccessService`](share-grant/ObservedNativeExtractionAccessService.java) · [`MicrometerNativeExtractionAccessObservation`](share-grant/MicrometerNativeExtractionAccessObservation.java) | 결과·사유별 지표, 식별자는 태그에 넣지 않음 |
| [통합 테스트 발췌](tests/GrantReliefIntegrationTest.excerpt.java) | 복구되는 경우와 복구되면 안 되는 경우 |
| [spec](../harness/examples/native-share-grant-conflict-recovery/spec.md) | 원인 경로·요구사항·재승인 이력 |
