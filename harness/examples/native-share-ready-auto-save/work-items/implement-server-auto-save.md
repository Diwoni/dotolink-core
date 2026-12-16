# Work Item: 서버의 원자적 자동 저장과 구앱 호환 완료 계약

Status: Merged
Feature slug: `native-share-ready-auto-save`
Work ID: `implement-server-auto-save`
Approved spec ref: 5a4f39df364b9fc95f333ed82559ae42e2e8389a
Surfaces: backend, infra, repository, shared
Path scope: backend/src/main/java/com/pinpop/extractionjob/, backend/src/test/java/com/pinpop/extractionjob/, backend/src/test/resources/extraction-job/, backend/src/main/java/com/pinpop/extractioncompletion/, backend/src/test/java/com/pinpop/extractioncompletion/, backend/src/main/java/com/pinpop/placeresolution/application/port/in/PrepareNaverPlaceCandidatesUseCase.java, backend/src/main/java/com/pinpop/placeresolution/application/port/in/NaverDurableSourceUseCase.java, backend/src/main/java/com/pinpop/placeresolution/application/service/NaverSourceResolutionService.java, backend/src/main/java/com/pinpop/placeresolution/application/service/proof/NaverDurableSourceService.java, backend/src/test/java/com/pinpop/placeresolution/, backend/src/main/java/com/pinpop/savedplacecard/application/port/in/, backend/src/main/java/com/pinpop/savedplacecard/application/port/out/neutral/, backend/src/main/java/com/pinpop/savedplacecard/application/service/neutral/, backend/src/main/java/com/pinpop/savedplacecard/infrastructure/neutral/, backend/src/main/java/com/pinpop/savedplacecard/bootstrap/neutral/, backend/src/main/java/com/pinpop/savedplacecard/bootstrap/database/, backend/src/test/java/com/pinpop/savedplacecard/, backend/src/main/java/com/pinpop/myhome/bootstrap/, backend/src/test/java/com/pinpop/myhome/bootstrap/, backend/src/main/java/com/pinpop/placeenrichment/bootstrap/neutral/, backend/src/main/java/com/pinpop/placeenrichment/bootstrap/outbox/, backend/src/test/java/com/pinpop/placeenrichment/bootstrap/, backend/src/main/java/com/pinpop/auth/bootstrap/database/, backend/src/test/java/com/pinpop/auth/bootstrap/database/, backend/src/test/java/com/pinpop/runtime/isolation/, backend/src/test/java/com/pinpop/extraction/architecture/, frontend/packages/shared/src/extraction-job/, frontend/packages/shared/src/index.ts, infra/postgresql/sql/V49__add_extraction_auto_save.sql, infra/postgresql/runtime/provision-auth-runtime.sql, infra/postgresql/runtime/provision-auth-runtime.sh, infra/postgresql/tests/, infra/aws-dev/runtime/migrator/, infra/aws-dev/runtime/bin/host-runtime, infra/aws-dev/runtime/roles/runtime/tasks/main.yml, infra/aws-dev/runtime/tests/, infra/aws-prod/release/migrator/, infra/aws-prod/release/manifest.example.json, scripts/infra/aws-prod/release/tests/, infra/local/shared-enrichment/, scripts/infra/place-images/shared-local.sh, scripts/infra/place-images/shared-local-integration.py, docker-compose.dev.yml, .github/workflows/postgresql-local.yml, infra/gocd/ci/runtime/steps/postgresql-25.sh, infra/gocd/ci/pipelines/contracts.json, infra/gocd/ci/tests/pipeline-parity.test.mjs, infra/gocd/deploy/dev/tests/delivery.test.mjs, infra/gocd/server/tests/foundation.test.mjs, scripts/harness/select-infra-checks.mjs, scripts/harness/select-policy-checks.mjs, scripts/harness/policy-reuse.mjs, scripts/harness/tests/, docs/architecture/current-state.md, docs/runbooks/native-share-ready-auto-save.md
Acceptance criteria: AC1, AC2, AC3, AC4, AC5, AC9, AC10
Depends on: N/A
Owner: main-agent
Merged ref: 07930407dc22637c613548250b8b2ff294e929d6
Verification base ref: 5a4f39df364b9fc95f333ed82559ae42e2e8389a
Verification result: Pass
Verified by: pinpop-verifier.verify_share_auto_save_server
Verified at: 2026-11-09T09:23:13Z
Review result: Pass
Reviewed by: pinpop-reviewer.review_auto_save_preparation
Reviewed at: 2026-11-09T09:33:22Z

## Scope

- 원 SourceProjection의 전체 quality와 각 단일 후보로 eligibility를 판정하고 frozen hybrid admission/receipt·partial/수동 fallback을 구현한다. 기존 no-header HMAC·wire·MANUAL Job은 그대로 보존한다.
- extractioncompletion의 좁은 bootstrap bridge와 internal save use case를 통해 기존 neutral 저장 preflight/writer·identity/source 선택·보상·보강 예약을 공유한다. 새로운 saved-place 공개 API나 Worker MVC/query/manual proof graph는 만들지 않는다.
- completion/result/save/outbox/push를 단일 transaction으로 확정하고 definitive 실패 savepoint와 unknown commit 재조회를 구별한다. 기존 provider-once/rights/owner/epoch·동시 manual save를 유지한다.
- 새 completion wire·summary actionable highlight·push v2/device capability와 Shared strict reader를 추가한다. 신규 resolution의 APP_ENTRY는 READY·PARTIAL 완료의 일반 앱 진입을 뜻하며 INBOX/RESULT와 엄격히 구분한다. 구앱 no-header exact 구조와 same-account 기존 선택 저장의 중복 방지를 검증한다.
- V49 companion record/device capability/push CHECK, minimal ACL·readiness·provision, 현재 dev/prod/local migration package·CI·GoCD parity와 exact Harness input mapping을 포함한다. V1–V48 SQL은 불변이고 과거 fixture를 최신 snapshot처럼 덮어쓰지 않는다.
- My Home/보강 bootstrap 변경은 내부 저장의 기존 activity 및 DB 예약을 Worker에 연결하는 범위뿐이다. 보상 규칙·모델/provider·예산·controller/query graph를 바꾸지 않는다. Shared root index는 새 pure contract export에 한정한다.
- migration 소비자의 넓은 디렉터리 scope는 V49 package/catalog/test 기대값·등록·회귀만 허용한다. Harness의 lifecycle·승인·unknown-path 정책이나 deploy 권한을 바꾸지 않는다. actual exact path mapping/회귀를 함께 구현하며 범용 allowlist로 우회하지 않는다.
- runbook은 server-first·schema/runtime readiness·old/new client·device downgrade·rollback/drain을 설명하고 current-state에는 이 Work의 실제 구현만 기록한다.

## Merge Safety

- Approved spec과 두 Planned Work가 develop에 먼저 병합된 뒤 이 Work와 declared source만 변경한다. spec/review/다른 Work/과거 완료 artifacts를 수정하지 않는다.
- 서버·schema·Shared를 한 deployable source 단위로 전달하며 새 Native producer는 후속 Work다. 기존 앱/Web 요청에는 opt-in이 없으므로 기존 수동 흐름을 유지한다. schema 미준비 opt-in 요청은 typed unavailable로 닫고 조용한 manual fallback은 없다.
- 사용자 지시로 자동 저장 successor는 V49다. 정정 spec 선병합 후 번호 연결을 준비하고, W1 최종 통합·검증·merge는 별도 공용 사진 다운로드 복구의 V48 Work(#2300)가 실제 develop에 병합된 comparison base에서 수행한다. V48 `V48__support_shared_photo_scoped_retry.sql`의 SQL/history/checksum과 사진 실행 pin·Job/receipt row·CHECK/ACL을 보존하고 기존 소비자에 V49만 추가한다. 네이버 저장 목록 가져오기는 V50 후속 작업이며 이 Work의 선행 조건이 아니다. 선행 V48 복사·placeholder·다른 기능 source 혼입은 금지한다. 번호/계약이 다시 충돌하면 재계획한다. source 검증 중 실제 개인·공유·운영 DB/라이브 APNs/provider를 사용하지 않는다.
- 이 Work 완료 후 Native Work가 현재 API/Shared contract를 사용한다. 두 실제 Work merge를 포함하는 고정 E에서 통합 검증하고 source-free closure한다.

## Verification Plan

- Parent spec의 spec-impact-v1 row와 current-diff 실제 하한을 합치고 final `pnpm run harness:check`를 실행한다. 별도 target none은 backend/shared/infra·강제 Web/Native consumer·선택된 policy를 줄이지 않는다.
- AC1/AC2: 전체/부분/빈/복수/주소형/context·region·limit·rights matrix, 기존 exact wire/digest replay와 new wrapper/body/header malformed fixture를 검사한다.
- AC3/AC4: 실제 disposable DB admission→completion→common save core→receipt/outbox에서 duplicate·동시 manual·withdrawal/epoch/revoke·삭제 후 replay·source CHOOSE·write 중 실패·unknown commit을 확인한다. all-or-none과 추가 provider0을 assert한다.
- AC5/AC10: 실제 delivery claim/dispatch→loopback APNs와 strict Shared parser를 연결하고 정상/기존 재확인 copy·권한 없음·downgrade·generation·timeout/429/5xx/410·새 type 구앱 발송0을 검사한다.
- AC9: `bash infra/postgresql/tests/extraction-auto-save-v49.sh`와 실제 selected migrator/runtime-tools/static/gocd-control 및 별도 production/local/parity 소비자 검사를 실행한다. fresh V1–V49/populated V48→V49/repeat/rollback·V1–V48 old row/checksum와 사진 복구 V48의 NULL/v1/v2 pin·Job/receipt 보존·ACL/FK/CHECK/unique negative를 포함한다. Runtime isolation은 Worker internal seam 존재와 공개 API/proof/query graph 부재를 모두 확인한다.
- Main의 구현 검사, 독립 verifier의 AC/실제 명령·ref 확인, reviewer의 계약/동시성/호환성 검토를 구별한다. exact V/current candidate의 command/exit/count/duration을 기록하며 필수 DB 검사의 skip은 Pass가 아니다. source 변경 뒤 미병합 evidence chain은 재구성한다.

## Verification Results

Result: Pass

- Source candidate `a57f417c500e7af53569831f16bc8d95e38e0877`의 94개 변경 경로를 exact V 및 Approved ref `5a4f39df364b9fc95f333ed82559ae42e2e8389a`와 비교했습니다. 독립 verifier가 clean 상태, merge-base, 승인 spec·두 Planned Work의 불변과 W1 scope를 확인했습니다. 실제 사진 복구 V48 merge `df636772770c5f220d3712fd088ae434fa378e9c`를 포함하며 V1–V48 SQL 48개는 byte-identical입니다.
- Command: `pnpm run harness:check`
  - Result: Pass, exit 0, `work-candidate/full`, 6,684.53초. 이 wall time에는 같은 후보의 Backend 전체 재실행과 Gradle 동시 쓰기를 피하기 위한 진행 대기를 포함합니다. 원래 명령을 생략하지 않았습니다. 현재 topology/content/secret/lifecycle/document/parity를 확인했고 policy 12그룹 1,484건을 실제 실행했습니다(재사용 0).
  - frozen install 1회, Shared 전체 114파일/1,858건과 bare export 22건, 강제 Web/Native typecheck 각각 1회가 통과했습니다. Backend 명령 1회는 12초에 성공했으며 Java `:test`는 아래 동일 후보의 실제 전체 성공 실행에 대한 정상 `UP-TO-DATE`입니다. Java 테스트를 두 번 실행했다고 계산하지 않습니다.
  - Infra의 literal `gocd-control`(92건/14.096초), `migrator`(404.051초), `runtime-tools`(55.318초), `static`(33.097초) 모두 exit 0입니다. 실제 배포 패키지의 V1–V49와 재실행·TLS·권한·유지 데이터 검사를 포함합니다.
- Command: `pnpm run be:check`
  - Result: Pass, exit 0, 2,055.79초. 같은 clean candidate에서 Java 882 suites/6,864건 중 실패·오류 0, 기존 외부 Naver HTML opt-in 1건만 skip입니다. 필수 DB·feature 검사에는 skip이 없습니다. Node 71건과 사진 클라이언트 3건도 통과했습니다.
  - 최초 전체 실행은 기존 V22 지도 fixture의 JDBC 초기 SSL 연결 timeout 1건으로 실패했습니다. 코드 변경 없이 해당 클래스 7건이 20.12초에 통과한 뒤 전체를 재실행해 위 성공을 확인했습니다. 실패 로그를 성공으로 덮어쓰거나 집중 재실행만으로 전체 Pass를 판정하지 않았습니다.
- Command: 현행 `infra/gocd/ci/pipelines/contracts.json`의 PostgreSQL canonical step 4–25 및 cleanup 27을 그대로 실행한 로컬 Compose CI
  - Result: Pass, 같은 source candidate의 23단계 모두 exit 0, 852.17초. 각 script/workflow SHA를 검증하고 API·Worker 기동, V49 및 기존 migration 회귀, 일회용 자원 정리를 실제 실행했습니다. 원격 GoCD 실패에 대한 사용자 예외는 이 로컬 검사를 대체하지 않습니다.
- Command: `bash infra/postgresql/tests/extraction-auto-save-v49.sh`
  - Result: Pass, disposable DB fresh V1–V49, 데이터가 있는 실제 V48→V49, repeat/transaction rollback, CHECK/FK/unique와 table/column ACL, exact predecessor/history/readiness 및 과거 READY backfill 0을 확인했습니다. 사진 복구 V48의 NULL/v1/v2 FULL/PHOTO_REPAIR pin·Job/receipt/source/snapshot/attempt와 checksum을 보존했습니다.
- Command: production release migrator TLS smoke, actual GoCD package, `python3 -B scripts/infra/place-images/shared-local-integration.py`, production source 검사 및 GoCD parity 검사
  - Result: Pass. 실제 production package의 fresh V49·반복·negative TLS, local guard의 새 V49 및 데이터가 있는 V37→V48 guard→명시적 V49 이동·소유권/권한/기존 볼륨 보존, parity 59건을 확인했습니다. 일회용 환경을 정리했으며 운영 RDS·사용자 로컬 DB에 적용하지 않았습니다. 첫 Docker download timeout과 후속 성공 실행은 구별했습니다.
- Command: non-loopback network deny wrapper의 actual runtime architecture/isolation 회귀
  - Result: Pass, 15 suites/42건, skip 0, 67.37초. Worker 내부 저장 seam을 포함하면서 MVC·public 저장 API·manual proof·query graph를 추가하지 않는 것을 확인했습니다.
- Command: 실제 Backend 생산 Job/push JSON을 `PINPOP_EXTRACTION_COMPLETION_FIXTURE_DIR`로 지정한 Shared extraction 회귀
  - Result: Pass, 8파일/64건. 독립 verifier도 mandatory 두 fixture를 사용하는 completion 9건을 1.22초에 실행해 성공했습니다. 존재하지 않는 생산 fixture를 임의 JSON으로 대체하지 않았습니다.
- AC1: Pass. 전체 READY/각 단일 후보의 1·N행/중복행 저장과 partial·빈·복수·주소형·context·identity·limit 거절을 eligibility와 실제 DB 회귀로 확인했습니다.
- AC2: Pass, 서버 범위. 기존 no-header wire/HMAC, 신규 mode 충돌·parent retry 상속·미준비 capability 거절·strict outer-v5/inner-v4 및 과거 Job backfill 0을 확인했습니다. Native pending journal은 W2가 검증합니다.
- AC3: Pass. 실제 원자적 completion/save/receipt/outbox·보상·보강 예약, 응답 유실 재조회·bounded retry·동시 manual·중복 완료와 삭제 후 replay의 중복/재생성 방지를 확인했습니다.
- AC4: Pass. source CHOOSE/identity·명확한 SQL 실패의 전체 rollback, owner/rights/epoch/retention/fence 차단, TooLarge UNAVAILABLE 및 일반 조회 오류의 typed 실패를 확인했습니다.
- AC5: Pass. actual claim→delivery→loopback APNs에서 신규 저장과 기존 저장 재확인 문구, opaque payload·capability/generation 차단·429/503/410 및 timeout/권한 회귀를 확인했습니다. 기존 저장 재확인 경로의 실제 DB→push 검증 공백도 해소했습니다.
- AC9: Pass. 실제 V48 보존·V49 migration/readiness/ACL, dev/prod/local package·finite Harness/GoCD mapping과 API/Worker 격리를 확인했습니다.
- AC10: Pass, W1 범위. 실제 admission/completion/common save/push·Job producer→Shared와 manual fallback, server-first·구/신 앱 혼재·drain/rollback 인계를 확인했습니다. Native/UI 통합 및 fixed-E aggregate closure는 후속 단계입니다.
- 열린 verifier blocker는 없습니다. 이 결과는 서버·Shared source Work의 판정이며 운영 migration/deploy, 라이브 provider/APNs, 실기기 OS 공유 또는 TestFlight 검증을 의미하지 않습니다. Main이 기록한 initial Implemented snapshot에 독립 reviewer와 최종 PR gate를 이어서 적용합니다.

## Review Results

Result: Pass

- Exact Approved ref/비교 기준 V `5a4f39df364b9fc95f333ed82559ae42e2e8389a`, source candidate `a57f417c500e7af53569831f16bc8d95e38e0877` 및 initial Implemented verifier commit `167666eff4b487178b7f58186ed0e92198ca4728`를 독립 검토했습니다. source 94개와 W1 문서만 승인 scope에서 변경됐고 Spec·W2와 V1–V48 SQL 48개는 불변입니다. 초기 전이는 허용 verifier metadata/결과만 변경했으며 reviewer와 merge ref를 보존했습니다.
- 원자적 completion/save/receipt/outbox와 기존 보상·보강 예약, savepoint의 전체 수동 fallback 및 unknown commit 재조회, frozen hybrid admission·기존 no-header wire/HMAC, capability/generation·privacy 경계를 확인했습니다. Worker 내부 seam에 한정하고 공개 저장 API·MVC/manual proof/query graph를 추가하지 않습니다.
- 실제 V48 predecessor/checksum·photo pin/Job/receipt/ACL 보존, V49 readiness와 최소 권한, dev/prod/local package 및 명시적 server-first·혼재·drain/rollback 인계를 확인했습니다. 기존 capability gate·UNAVAILABLE target·실제 기존 장소 push·V48 보존 finding은 해소됐습니다.
- 동일 source/base의 최종 Harness exit 0, 실제 Backend 6,864건의 실패/오류 0, Compose CI 23단계 exit 0 및 별도 DB/production/local/runtime/strict wire 결과를 대조했습니다. Backend의 기존 public-HTML opt-in skip 1건과 Harness의 정상 Java UP-TO-DATE를 실제 전체 테스트 실행과 구분한 기록이 타당합니다. 리뷰 중 중복 heavy suite나 tracked 수정은 수행하지 않았습니다.
- 열린 blocker는 없습니다. 판정은 AC1/AC2/AC3/AC4/AC5/AC9/AC10의 W1 서버·Shared 범위입니다. W2 재기준화·검증, fixed-E aggregate closure와 운영 DB/AWS/provider/APNs/실기기/TestFlight 실행을 포함하지 않습니다. 최종 완료 문서가 포함된 candidate에서 PR gate를 새로 실행한 뒤 병합합니다.
