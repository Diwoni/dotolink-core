# 링크 정보 추출 파이프라인 부하 측정 도구

지연이 고정된 가짜 업체 서버로 개선 전과 개선 후 파이프라인을 같은 조건에서 반복 비교한다.
실제 업체(유료)는 마지막 확인용으로 한 번만, 사용자가 확인한 뒤에 쓴다. 이 도구는 실제 업체를 호출하지 않는다.

> 전체 작업 흐름과 수치(개선 전 → 개선 후)는 [reports/PORTFOLIO-LOG.md](reports/PORTFOLIO-LOG.md)에 정리돼 있다.
>
> 현재 코드는 Relay·RabbitMQ 추출 경로를 걷어낸 PostgreSQL 작업 큐 방식이다. 개선 전 조건(`before-*`)은
> 보존해 둔 이미지 `dotolink-perf-backend:before-measured`(git 태그 `before-measured`)로 실행한다.

## 구성

| 파일 | 역할 |
|---|---|
| `bench.py` | 실행기. 빌드, 스택 기동, 투입, 수집, 반복 요약을 맡는다 |
| `conditions.json` | 조건 행렬(개선 전: consumer 수 × Gemini permit, 개선 후: 실행 슬롯 × Gemini permit × coordinator 입장 상한)과 투입 방식, 측정 계획 |
| `fake-provider/server.py`, `config.json` | Instagram 공개 페이지, Apify, Gemini `generateContent`, Naver Local/Geocode/Tavily를 흉내 내는 서버. 지연과 fallback 비율은 config에서 바꾼다 |
| `compose/perf.override.yml` | `docker-compose.dev.yml`에 덧씌우는 가짜 업체 모드 설정 |
| `compose/Dockerfile.backend` | `pinpop-backend:local-dev` 런타임에 이 스냅샷의 jar만 교체한 측정용 이미지 |
| `tools/PerfSessions.java` | 측정용 DB에 테스트 사용자 N명을 만들고, 제품 코드의 발급 경로로 Native 세션을 발급한다 |

백엔드에 추가하거나 바꾼 코드는 다음 네 곳뿐이다. 모두 환경 변수가 없으면 아무 동작도 하지 않는다.
- `JdbcExtractionJobStore`: `PINPOP_PERF_ADMISSION_LIMITS_DISABLED=true`이면 접수 한도(사용자당 비종결 3건·시간당 20·일 100건, 전역 비종결 100건·일 500건)를 해제한다. 측정 스택 API에만 켠다.
- `AuthDatabaseBootstrapConfiguration`: `PINPOP_PERF_AUTH_DB_CONNECTION_TIMEOUT_MILLIS`가 있으면 DB 연결을 기다리는 시간을 그 값으로 바꾼다. 측정 스택은 2000ms(제품은 500ms)이고 풀 크기 5는 그대로다. 100건을 한꺼번에 넣었을 때 연결 대기 초과로 503·500이 나던 문제(2026-11-30 첫 회차 무효) 때문에 넣었다.
- `backend/.../perf/bootstrap/FakeProviderRoutingConfiguration.java`(Worker 전용): `PINPOP_PERF_FAKE_PROVIDER_ORIGIN=http://127.0.0.1:<port>`이 있을 때만 Apify와 Naver(Local/Geocode/Tavily, 공유 transport) 요청의 **목적지만** loopback으로 바꾼다. 원래의 https URL 검증, deadline, permit은 그대로 거친다.
- `InstagramPublicDocumentAcquisition.loopbackPerfRoute(...)`: 대상 URL 검증은 원래대로 하고, 물리적인 GET만 loopback으로 보낸다.
- Gemini는 기존 설정 `MODEL_INFERENCE_GEMINI_BASE_URI`(loopback 허용)를 쓴다.
- Gemini permit 2/4/8은 기존 설정 `PINPOP_ENRICHMENT_WORKER_CAPACITY_PROFILE`의 standard/balanced/dev-balanced로 바꾼다. 이 값은 Naver-direct permit과 place-enrichment delivery 수도 함께 바꾸지만, 이 파이프라인에서는 둘 다 꺼져 있다.

## 안전장치

- Worker는 `internal: true` 네트워크에만 붙어 있어 외부 DNS와 egress가 없다. 실측에서 `api.apify.com` 이름 해석이 실패하는 것을 확인했다.
- 가짜 서버는 Worker와 network namespace를 공유한다. 그래서 Worker 안의 `127.0.0.1:18999`가 곧 가짜 서버다.
- 업체 자격 증명은 모두 `perf-fake-*` 더미 값으로 덮어쓴다. `.env.local`은 인증 키를 위해서만 compose에 넘기며, 실행기가 내용을 출력하지 않는다.
- 세션 토큰은 `perf/.state/sessions/`에 0600 권한으로 저장한다. `perf/.state`, `perf/.build`, `perf/results`는 gitignore 대상이다.

## 사용법

```bash
python3 perf/bench.py build                                   # bootJar + 세션 도우미 + 측정용 이미지
python3 perf/bench.py up --condition before-c1-g2             # (run이 조건을 바꿀 때 자동으로 다시 띄운다)
python3 perf/bench.py run --condition before-c1-g2 --workload trial10 --reps 1
python3 perf/bench.py matrix --phase before --workload burst50   # 개선 전 4개 조건 × 3회
python3 perf/bench.py campaign --plan before100      # 개선 전 본측정 21회(백그라운드 권장), --resume <폴더>로 이어서
python3 perf/bench.py summarize perf/results/<조건>/<투입>/<시각>
python3 perf/bench.py down            # --volumes를 붙이면 DB 볼륨까지 지운다
```

투입 방식(`conditions.json`의 `workloads`):
- `burst`: N건을 barrier로 한꺼번에 제출한다
- `rate`: 분당 R건씩 고정 간격으로 제출한다(open loop)
- `slots`: 슬롯 K개를 계속 채운다. 한 건이 끝나면 다음 건을 제출한다(closed loop)

반복 규칙: 같은 조건을 기본 3회 반복한다. 회차마다 Job 관련 테이블, quota, `perf.job_events`, `pg_stat_statements`, 가짜 서버 통계를 초기화한다. shortcode는 회차마다 새로 만들기 때문에 source-context 캐시는 적중하지 않는다. Apify fallback 위치는 입력 순번으로 고정한다(기본 비율 0.1이면 10건 중 10번째, 50건 중 10·20·30·40·50번째). 그래서 모든 조건과 회차가 같은 입력 구성을 쓴다.

## 수집 항목 (결과 폴더 `perf/results/<조건>/<투입>/<UTC시각>/`)

- `run.json`: 조건, 이미지 ID, jar SHA, 가짜 서버 설정, Docker VM과 컨테이너별 CPU·메모리 제한
- `rep-N/job-timings.json`: 건별로 접수 → outbox 생성 → relay 선점 → 발행(`published_at`) → Worker 선점(PROCESSING 전이) → provider dispatch → 완료 시각과 전체 이벤트
- `rep-N/fake-calls.jsonl`, `fake-stats.json`: 업체별 호출의 시작·끝 시각, 실제 동시 호출 최댓값
- `rep-N/worker-prometheus-{before,after}.txt`: `pinpop_provider_concurrency_*` 지표(permit 대기는 stage.wait의 증분), Hikari, JVM
- `rep-N/docker-stats.jsonl`: 2초 간격의 CPU, 메모리, 네트워크, 블록 I/O
- `rep-N/pg-stat-statements.json`, `pg-stat-database.json`: 역할별 쿼리 호출 수. 실행기 자신의 폴링(`pinpop_migrator`)은 제외한다
- `rep-N/summary.json`, 상위 `summary.json`/`summary.md`: 회차별 지표와 중앙값, 범위(min..max), 사용한 Apify fallback 비율과 회차별 fallback 건수

측정 방법 메모:
- "선점" 시각은 `perf.job_events` 트리거에서 얻는다. 처음으로 `attempt_count`가 증가한 시각, 즉 PROCESSING 전이 시각이다. 트리거는 측정 스택에만 설치하며, 개선 전과 후에 똑같이 붙는다.
- 완료 감지는 DB 폴링(0.5초)으로 한다. API 상태 폴링 부하가 결과에 섞이지 않게 하려는 것이다.
- `db statement calls / job`에는 Relay와 consumer의 유휴 폴링도 들어간다. 실행 시간이 길수록 커지므로 실행 시간과 함께 해석한다.

## Docker 자원 (2026-11-30 기록)

- Mac: 15 CPU, 24 GiB. Docker Desktop 29.7.2 VM: 15 CPU, 7.75 GiB(설정 파일 기본값이며 별도 변경은 없다)
- 비교 변수를 고정하는 장치는 컨테이너별 제한이다. api 1.0 CPU/768m, worker 0.5/512m, postgres 2.0/1g, rabbitmq 1.0/512m, fake 1.0/256m이며 `conditions.json`의 `defaults.resources`에 있다. 실제 적용 값은 회차마다 `run.json`에 남긴다.

## 시범 실행 (가짜 업체, 10건 한꺼번에, 1회, 당시 fallback 비율 0.4)

기본 fallback 비율은 이후 0.1로 바꿨다(직접 수집 성공 90%). 아래 수치는 0.4 기준이다.

| 조건 | 전체 시간 | e2e p50 | 접수→발행 max | 발행→선점 p50 | 선점 간격 p50 | 처리 중 최대 |
|---|---:|---:|---:|---:|---:|---:|
| before-c1-g2 | 107.3초 | 70.6초 | 46.8초 | 41.0초 | 5.38초 | 1 |
| before-c4-g4 | 61.4초 | 31.1초 | 48.3초 | 0.01초 | 5.01초 | 4 |

Relay가 5.0초 간격으로 1건씩 발행하는 것이 그대로 보인다. consumer를 4로 늘리면 발행 후 대기는 사라지지만, 선점 간격은 5초에 묶여 있다.

## 개선 전 본측정 계획 `before100` (conditions.json `campaigns`)

- 조건: C1G2(consumer 1, Gemini 2), C4G2(기준선), C4G4. 한 번에 하나만 다르다.
- 투입: burst100, rate40(분당 40건, 100건), slots4(100건). 세 조건 × (burst100, rate40) × 3회에 C4G2 × slots4 × 3회를 더해 총 21회다.
- 입력: 시드 20261130으로 고정한다. URL 100개, 순서, 게시글당 장소 1~3개, fallback 10건이 모든 회차에서 같다.
- 회차마다 Worker와 가짜 서버를 새로 띄우고 워밍업 5건을 돌린 뒤, Job·outbox·결과·quota·source-context 캐시·`place_observation_rights`를 비우고 측정한다. 워밍업 건은 결과에서 뺀다.
- 조건 순서는 회차마다 돌린다(1회차 C4G2→C1G2→C4G4, 2회차 C1G2→C4G4→C4G2, 3회차 C4G4→C4G2→C1G2).
- 거절, 실패, 미완료가 1건이라도 나오거나 실행기 오류가 나면 그 회차를 무효로 기록하고 멈춘다(`progress.jsonl`).
- 주의: 제품의 처리 마감은 접수 후 15분이고, 선점은 마감 120초 전까지만 된다. C1G2 burst100은 예상 약 11~12분이라 범위 안이지만 여유가 적다.

## 실제 업체 모드 (유료 호출)

마지막 확인용이다. 가짜 모드와 다른 점은 업체 호출이 실제 주소로 나간다는 것뿐이다.

- 설정 파일: `compose/perf.real.override.yml`. 가짜 서버 우회와 더미 자격 증명이 없고, Worker가 외부망에 연결된다. 자격 증명은 `.env.local`에서 온다.
- 조건에 `"providers": "real"`이 있으면 이 모드로 뜬다(`real-before-c4-g4`, `real-after-s4-g4`, `real-after-s8-g4`).
- 입력은 `real-inputs-100.json`의 실제 Instagram 링크를 파일 순서대로 쓴다. 워밍업은 하지 않는다.
- **`--confirm-real-providers` 옵션이 없으면 실행을 거부한다.** 사용자가 비용을 승인한 뒤에만 붙인다.
- 실행 전에 Worker 안에서 가짜 우회 설정이 비어 있고 자격 증명이 더미가 아닌지 확인한다. 반대로 가짜 모드에서는 우회가 켜져 있지 않으면 실행하지 않는다.
- 실제 링크는 삭제된 게시글이나 업체 오류로 FAILED가 날 수 있다. 그래서 실제 모드에서는 거절·전송 오류·미완료만 회차를 무효로 하고, FAILED는 실패 코드와 함께 기록한다.
- Apify 빌드는 이 설정에서 `0.0.884`로 덮어쓴다(`PERF_APIFY_ACTOR_BUILD`). 앱은 실행의 빌드 번호가 설정값과 다르면 `APIFY_BUILD_MISMATCH`로 실패 처리한다.
- provider별 시간당 예산은 예전 실제 50건 측정과 같이 1,000,000으로 풀려 있다. 지출은 고정된 입력 수와 자동 재시도 없음으로 제한된다.

```bash
python3 perf/bench.py campaign --plan real-check1 --confirm-real-providers    # 실제 링크 1건: 자격 증명과 Apify 빌드 확인
python3 perf/bench.py campaign --plan real-compare --confirm-real-providers   # 같은 100건을 개선 전 이미지와 현재 코드로 연달아 1회씩
```

2026-11-30 사전 점검과 1건 확인:
- `.env.local`의 Apify 토큰이 401(무효)이어서 사용자가 새 토큰으로 바꿨다. 설정된 빌드 0.0.798은 최근 빌드 200개 안에 없었고, actor의 latest는 0.0.884였다.
- `real-check1`(직접 수집 끔, 실제 링크 1건): READY, 장소 후보 1건, 전체 22.2초. Apify 수집 약 16초, Gemini 약 4초, Naver 약 0.4초. Apify·Gemini·Naver 호출이 각 1회였고, 빌드 0.0.884로 만든 실행을 앱이 그대로 받아들였다.
- Apify 사용액은 이 1건으로 약 0.003달러 늘었다(FREE 요금제, 월 한도 5달러).

## Worker 장애 복구 실험

```bash
python3 perf/bench.py crash --condition after-s4-g4     # 현재 코드
python3 perf/bench.py crash --condition before-c4-g4    # 보존한 개선 전 이미지
```

Job 40건을 넣고 8건이 끝나면 Worker를 SIGKILL로 죽인 뒤 10초 후 다시 띄운다. 종료 순간의 Job별 상태, 최종 결과, 복구 시간, 유실·중복 호출 건수, 풀리지 않은 Apify permit을 `perf/results/crash/`에 남긴다. 이 실험에서만 가짜 업체 서버가 네트워크를 소유하고 Worker가 거기에 붙는다(`compose/perf.crash.override.yml`). 그래야 Worker가 죽어도 가짜 서버가 살아 있다. 결과 요약은 `reports/crash-recovery.md`에 있다.
