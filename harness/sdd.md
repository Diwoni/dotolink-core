# PinPop Spec-Driven Development

이 문서는 PinPop의 change class, spec lifecycle, approval gate, 역할, 검증 완료 조건의 source of truth입니다.

## Principles

- 모든 변경에 같은 무게의 문서를 요구하지 않습니다.
- 기능 계약은 `spec.md`, 공통 구조 결정은 ADR, 현재 구현 설명은 architecture 문서가 담당합니다.
- 구현과 tracked file 수정은 main agent가 수행합니다. Subagent는 planning, verification, review만 수행합니다.
- 승인되지 않은 spec을 구현하지 않습니다.
- Spec-gated 변경은 `spec PR -> one or more work PRs -> closure PR`로 전달합니다.
- 실행하지 못한 필수 검사는 성공으로 간주하지 않습니다.
- 아직 구현되지 않은 AI/provider/infra를 현재 시스템 계약처럼 문서화하지 않습니다.

## Source Of Truth Priority

1. `docs/specs/features/<slug>/spec.md`와 `work-items/*.md`
2. `docs/executions/<slug>/<execution-id>.md`
3. `docs/decisions/*.md`
4. `docs/rules/product-principles.md`, `docs/rules/surfaces/`
5. `docs/harness/roles/*.md`
6. `docs/architecture/current-state.md`
7. `docs/rules/domains/`
8. `docs/architecture/proposals/*.md`

`.codex/agents/`, `.agents/skills/`, `.claude/agents/`, `.claude/skills/`는 위 계약을 도구 문법으로 연결하는 adapter입니다. 충돌하면 이 문서와 공통 역할 계약이 우선합니다.

## Change Classes

| Class | Examples | Permanent artifact | Gate |
| --- | --- | --- | --- |
| `small` | 비계약 문서, 기존 계약 안의 프론트 유지보수 | 없음 | 단일 PR + 관련 검증 |
| `feature` | 새 화면·기능, endpoint, job, domain behavior | spec/work | 승인 + verifier + closure |
| `contract` | API/data/security/privacy/shared state | spec/work/review | 승인 + verifier + reviewer + closure |
| `high-risk` | migration, credential, network/deploy, paid provider | spec/work/review/execution | contract gate + 별도 실행 승인 |

먼저 아래 `small`의 의미와 범위를 판단합니다. 해당하지 않는 spec-gated 변경의 surface 하한은 `backend|web|native|repository=feature`, `shared=contract`, `infra=high-risk`이며 여러 surface는 가장 높은 하한을 적용합니다. API/data/security/privacy 계약, Backend source, infra/workflow와 Harness 계약 변경은 기존 승인 절차를 따릅니다. Spec schema에 small이나 새 class를 추가하지 않습니다.

### Small Frontend Changes

기존 제품·데이터·보안 계약 안의 스타일·문구·모달·탭·기존 기능 연결·내부 화면 이동, UI props·표시 상태·variant, 디자인 토큰·공용 표현 helper는 small로 처리할 수 있습니다. API DTO·저장/삭제/결제의 의미·도메인 상태/validation·인증/권한/개인정보·외부 callback/link·dependency/build/deploy 계약 변경과 새 제품 기능은 포함하지 않습니다. 기존 Reviewed spec의 색상·간격·표현·내부 Back 같은 허용된 UI 상세는 후속 small PR과 관련 테스트로 유지보수하며 historical artifact를 고치거나 새 spec을 요구하지 않습니다. 제품 계약과 architecture의 module/dependency 경계는 유지합니다.

Small은 `develop` 대상 단일 PR입니다. Main이 요청과 diff의 의미를 판단하고 기존 PR 설명에 변경 내용·small 판단 이유·실제 검사와 화면/동작 확인 결과를 간결하게 남깁니다. 별도 spec/work/closure·정형 확인서·승인·planner/verifier/reviewer 호출은 필수가 아닙니다.

Artifact 없는 프론트 변경의 자동 허용 범위는 다음과 같습니다.

- Directory roots: `frontend/apps/web/src/`, `frontend/apps/web/public/`, `frontend/apps/web/e2e/`, `frontend/apps/native/src/`, `frontend/apps/native/assets/`, `frontend/packages/shared/src/`, `frontend/packages/design-system/src/`, `frontend/packages/design-system/test/`.
- Exact files: `frontend/apps/native/App.tsx`, `frontend/apps/native/global.css`.
- Content-only Native branding exceptions: `frontend/apps/native/app.json`의 `expo.name`, `expo.icon`, `expo.android.adaptiveIcon.foregroundImage`, `expo.android.adaptiveIcon.backgroundImage`, `expo.web.favicon`; `frontend/apps/native/plugins/withPinPopShareIngestion.cjs`의 기존 extension/host `CFBundleDisplayName` 두 literal; `frontend/apps/native/ios-share-extension/ShareViewController.swift`의 기존 로그인 안내 앱 이름 prefix. [ADR 0029](../decisions/0029-harness-native-branding-small.md)의 existing regular `100644`, 모든 snapshot, 엄격한 JSON·local PNG·이름 검사와 나머지 구조/원문 동일성을 만족해야 한다. `backgroundImage`만 선택적으로 추가·제거하며 다른 leaf와 부모 object는 유지한다.
- Root `README.md`, `LICENSE`, root `LICENSE.*`, `CHANGELOG.md`와 `docs/architecture/proposals/`는 함께 바꿀 수 있습니다. 프론트 source가 하나 이상 필요하고 모든 변경 경로가 이 범위 안이어야 합니다.

기존 infra/workspace 판정을 먼저 적용하여 nested manifest/deploy도 제외합니다. 위 exact-content 브랜딩 예외 외의 Root config, Native `index.ts`, package manifest/lock/scripts, Shared data와 unknown package는 허용하지 않으며 export-only 검사 최적화는 small 허용 권위가 아닙니다. 기존 frozen 네 dataset의 old/new 경로와 relevant base/HEAD/index/worktree의 regular/missing representation을 확인합니다. Nonregular는 small에서 제외하고 조회/content/secret/identity 오류는 실패합니다.

Spec/work/review/execution artifact 변경은 기존 lifecycle을 우선합니다. Artifact 없는 허용 frontend는 `phase=small`로 받고, 나머지 source-only 변경은 기존 Approved/Planned Work 매칭을 유지합니다. 넓은 Work Path scope와 겹친다는 이유로 독립 small을 Work에 귀속하지 않습니다. 같은 UI diff의 정상 small과 누락 spec/Work evidence를 CI가 완전히 구분하지는 못합니다. 의미상 분류는 Main이 책임지고 CI는 기술 범위·명시적 artifact lifecycle·실제 검사를 확인합니다.

Small도 최종 `harness:check`와 기존 실제 app/package profile·forced consumer 검사를 실행하며 quick 성공만으로 대체하지 않습니다. 변경한 클릭·이동·화면과 필요한 통합 흐름을 확인하고 미확인 범위는 그대로 보고합니다. Shared focused에는 별도 closure가 없으므로 성공을 양쪽 앱 runtime 전체의 완전성 증거로 표현하지 않습니다. 모든 small에 Frontend 전체 검사를 추가하지는 않습니다.

기존 Approved Work 구현은 계속 승인 scope·AC·추가 targets·verifier/reviewer 의무를 마쳐야 합니다. Source-only frontend의 자동 small Pass는 승인된 Work 전체 검증이 아닙니다. Evidence 전에 담당 역할이 자동 선택되지 않은 승인 target도 기존 Verification Plan에 따라 실제 확인하고, Work artifact를 포함한 final gate는 선언과 실제 하한을 합쳐 새로 실행합니다. 독립 small에는 무관한 과거 spec의 target을 상속하지 않습니다.

## Planning And Domain Contract

새 spec-gated planning은 Planner가 활성 spec, accepted ADR, current-state, surface rule, `docs/rules/domains/README.md`와 affected domain 문서를 읽고 `Implementation Plan`과 merge-safe work decomposition을 제안합니다. Main agent만 이를 artifact에 기록합니다. 기존 Approved plan을 그대로 재개할 때는 Planner를 다시 호출하지 않습니다.

새 spec은 `Affected domains`와 `## Domain Impact`에 exact reference, handoff, deviation과 CBT 영향을 기록합니다. `none`도 README 검토와 구체적인 비영향 이유를 요구합니다. Domain Reference는 Proposed input이며 Approved spec이나 accepted ADR을 대체하지 않습니다. Domain reviewer 배정·별도 Pass·evidence를 승인 전제조건으로 요구하지 않습니다. 사용자 spec 승인과 work/closure의 독립 Verifier·Reviewer는 유지합니다.

[Domain reviewer gate 제거 spec](../specs/features/harness-domain-review-removal/spec.md)에 따라 신규 template은 `## Domain Review`를 생성하지 않습니다. 실제 domain-profile spec은 Domain Impact 직후와 Implementation Plan 직전의 해당 section을 0개 또는 1개 허용합니다. 본문의 assignment/result/evidence는 승인 권위가 없으며 중복·위치 변경·비정규 heading은 계속 거부합니다. Optional 기록도 Approved static snapshot의 일부로 Work/Closure에서 유무·본문을 보존하고 Reviewed tree는 변경하지 않습니다. 제거가 필요한 active Approved spec은 기존 material reapproval을 따르며 새 marker나 호환성 allowlist를 만들지 않습니다. 과거 일반 domain review 기록을 새 승인 요청의 근거로 사용하지 않습니다. 개별 Approved feature에 명시적으로 승인된 추가 검증 의무는 해당 feature의 material reapproval로만 변경합니다.

## Spec Layout

```text
docs/specs/features/<feature-slug>/
├── spec.md
├── work-items/
│   └── <work-id>.md
└── review.md
```

Initial spec PR의 모든 work item은 `Planned`입니다. material reapproval spec PR의 work item은 `Planned` 또는 `Superseded`이며, closure와 execution snapshot은 live `Merged`와 frozen `Superseded`로 구성됩니다. `review.md`는 reviewer가 필요한 closure에서만 생성합니다.

## Spec Lifecycle

```text
Draft -> Ready -> Approved -> Implemented -> Reviewed
```

### Draft And Ready

- `Draft`는 TODO나 blocking decision을 허용하고 구현하지 않습니다.
- `Ready`는 요구사항, non-goals, contract, AC, 검증, rollback과 work decomposition이 구현 가능하고 blocking decision이 없는 상태입니다.
- 둘 다 `Approval: Pending`이며 approval, implementation, verification과 review metadata를 canonical placeholder로 둡니다.

### Approved

다음이 모두 필요합니다.

- `Status: Approved`, `Approval: Approved`
- stable actor `Approved by`
- canonical UTC `Approved at`
- 구체적인 `Approval reference`

Approved spec과 Planned work snapshot은 source보다 먼저 `develop`에 merge합니다. Work PR 동안 spec의 contract, plan, AC와 placeholder evidence를 변경하지 않습니다.

### Material Reapproval

Scope/non-goal, 공개 계약, surface, dependency, persistence/migration, security/privacy, 주요 AC·검증·risk·rollback이 바뀌면 구현을 멈춥니다. Planner가 새 plan을 만들고 artifact-only spec PR에서 fresh approval을 받습니다. Source나 execution record를 섞지 않습니다.

Completed lineage가 없는 base-`Planned` item은 유지하거나 같은 reapproval PR에서 `Superseded`로 종료할 수 있습니다. `Superseded`는 reason, approval reference, UTC timestamp를 기록하고 이후 byte-immutable합니다. 이미 `Implemented`/`Merged`이거나 spec이 `Reviewed`인 artifact는 reset하지 않습니다.

## Work Item Lifecycle

```text
Planned -> Implemented -> Merged
       \-> Superseded
```

- `Planned`: Approved snapshot의 immutable static contract입니다. evidence와 merge ref는 canonical placeholder입니다.
- `Implemented`: 하나의 work PR이 declared source와 해당 work item만 변경하고 current candidate 검증, verifier와 필요한 reviewer를 마친 상태입니다. `Merged ref`는 `TODO`입니다.
- `Merged`: closure가 trusted `develop` first-parent의 실제 work merge SHA를 기록한 상태입니다.
- `Superseded`: fresh material reapproval에서 아직 completed lineage가 없는 Planned item만 종료한 상태입니다.

Work static contract는 title, feature/work ID, surfaces, `Path scope`, AC, dependency, owner와 Scope/Merge Safety/Verification Plan입니다. Work PR은 spec/review/다른 work를 수정하지 않고 dependency는 comparison base에서 이미 `Implemented`여야 합니다.

`Path scope`는 comma-space로 구분한 canonical exact path 또는 trailing-slash directory root입니다. Exact entry는 같은 path만, directory root는 segment-aware descendant를 허용합니다. 새 파일도 declared directory root 안이면 별도 artifact 없이 포함됩니다. 범위 밖 path, 다른 surface, contract/AC/dependency 변화는 구현 중 조용히 확장하지 않고 material reapproval로 돌아갑니다.

## Work Evidence

Validation authority: current-diff-v2

Work evidence binding: exact comparison base V and current candidate

- Verifier 전이는 정확히 한 `Planned -> Implemented` commit입니다. `Status`, Approved spec ref, Verification base ref, verifier fields와 Verification Results만 변경할 수 있습니다.
- Verifier-only item은 같은 commit에서 reviewer fields와 Review Results를 canonical `N/A`로 닫습니다.
- Reviewer-required item은 verifier snapshot 뒤 정확히 한 reviewer completion commit에서 reviewer fields와 Review Results만 변경합니다.
- `Merged ref`는 두 transition이 아니라 closure가 소유합니다.
- Verifier evidence 뒤 source가 바뀌면 `Implemented -> Implemented`, stale/reset 상태나 재사용 digest를 만들지 않습니다. 미병합 branch에서 evidence commit을 버리고 최신 source 위에 initial verifier/reviewer chain을 다시 구성합니다.
- Trusted endpoint `D`만 전진하고 comparison base `V`, candidate source와 static bytes가 같으면 evidence를 reset하지 않습니다. Rebase로 `V`가 바뀌면 현재 work만 다시 검증하고 evidence chain을 재구성합니다.
- Base-`Implemented` work와 `Reviewed` closure는 unrelated harness/develop history 때문에 소급 reset하지 않습니다.

## Closure

모든 live Work가 develop에 병합되면 당시 trusted develop을 clean worktree의 E로 고정합니다. E에는 Approved spec, 하나 이상인 모든 live Implemented Work와 frozen Superseded snapshot이 있어야 합니다. 이후 관련 source·설정·Harness·참조 문서가 병합돼도 같은 E에서 진행·재개하며 B의 영향 판정이나 최신 develop 재준비를 요구하지 않습니다.

Approved [stage Git 도구 Closure의 V42 검사 기준 정정](../specs/features/gocd-stage-tools-closure-v42-recovery/spec.md) R1–R4는 원 `gocd-stage-bound-delivery-tools`의 E0 `7decde41e6f8865eae87f422d0f066801683cb8d`에서 preparation이 11개 명령을 반환하고 실제 recipe 1–7 통과 뒤 8번 gocd-package가 V42/기대41의 `42 !== 41`로 25/26·exit1인 실패만 다룹니다. 원 8/11·exit1 실행과 같은 E0의 9–11 별도 진단 성공, 실패 assertion 뒤 미도달 검사를 구별하며 원 Spec blob `8dc7e4881cc112aeef1ba0307f0fcbae718ee611`·Implemented Work blob `c405a6eaf9352d3299edf2366627aff7e04d0a7d`·승인/static/evidence·39-path source와 실패 근거를 보존합니다. 이 successor의 명시 승인·Approved Spec/Planned Work 선병합, 두 줄 정정과 본 문단의 실제 검사·독립 verifier/reviewer·trusted develop 병합 뒤에만 그 실제 first-parent Work merge M1을 단일 E1으로 한 번 고정합니다. Successor own Closure는 clean E1에서 자기 승인 검사와 원 actual preparation의 실제 merge·scope·targets·literal recipe·전후 source/control identity 인계 및 원 두 blob 보존을 검증해 별도 source-free Reviewed PR로 먼저 완료합니다. 그 Reviewed 병합 뒤 원 feature는 같은 E1에서 원 전체 recipe·원 AC/합성 통합·독립 aggregate 검증/리뷰를 새로 마쳐 별도 Closure합니다. 이 새 승인만 이번 원 Closure의 재개 ref를 전향 보완하며 own 준비·과거 성공을 원 전체 Pass로 복사하지 않습니다. E0 overlay·완료 artifact reset·범용 reset API·미래 SHA 선기록·임의 최신 develop/E2 선택은 허용하지 않고 다른 실패나 develop 전진도 E2·범위 확대 권위가 아닙니다. 실제 AWS/provider·공유 DB·bootstrap/activation·원격 배포는 기존 별도 실행 승인 경계를 유지합니다.

Approved [모니터링 Closure workflow 비교 복구](../specs/features/production-monitoring-closure-workflow-recovery/spec.md) R3/R4는 원 `production-monitoring-readiness`의 E0 `f8cfdd89390ad5205d891a9b0a3b1e85cdfb4ce4`에서 실제 여섯 Work·272-path union 준비가 PostgreSQL workflow의 등록된 V40→V41 역사와 V41→V42 연결 묶음 판정을 거부해 exit1이고 recipe 반환·실행이0개인 실패만 다룬다. 이 successor의 명시 승인·Approved Spec/Planned Work 선병합, 보완 Work의 actual 검사·독립 verifier/reviewer와 trusted develop 병합 뒤에만 그 실제 first-parent Work merge M을 단일 E1으로 한 번 고정한다. 원 Spec/여섯 Implemented Work의 일곱 canonical blob·승인/static/evidence, E0 실패·0-command와 각121/81/45/39/13/5개·전체272개 frozen 입력을 보존하며 이 새 승인만 원 Closure 전체 검증·AC9/AC10의 재개 ref를 E1으로 전향 승계한다. Work candidate의 전체 union 판정은 정식 preparation이나 모니터링 통합 Pass가 아니다. Successor own Closure는 clean E1에서 자기 승인 검사와 원 real preparation의 실제 여섯 merge·scope·targets/literal recipe·전후 source/control identity 인계를 확인해 별도 source-free Reviewed PR로 완료한다. 그 Reviewed 병합 뒤 원 모니터링은 같은 E1에서 원래 전체 recipe·actual 하한·명시 검사·별도 metric/safe trace/log 짧은 integration 및 독립 aggregate 검증/리뷰를 마쳐 별도 Closure한다. 원 결과에 E0 실패·새 승인·actual M/E1·successor Reviewed ref·새 실제 결과를 구분하며 준비나 과거 Work Pass를 새 통합 Pass로 복사하지 않는다. E0 overlay·일반 reset API·임의 최신 develop 또는 E1 이후 실패를 이유로 E2 선택은 허용하지 않는다. 실제 AWS·운영/공유 DB·배포·flag-on·provider/메일은 기존 별도 execution 승인 경계를 유지한다.

Approved [추천 Closure workflow 연결 복구](../specs/features/recommendation-closure-workflow-recovery/spec.md) R1–R6는 원 `saved-place-recommendation-mvp`의 E0 `b31ac77bd242250ac624bcef75c9c6ce4e6c986e`에서 actual 세 Work·72/71/30-path 입력과 union156개를 준비하다 등록된 PostgreSQL H37→H39 역사와 H39→H40 연결의 묶음 판정이 exit1로 실패하고 recipe 반환·실행이 모두0개인 경우만 다룹니다. 이 successor의 명시 승인·Approved Spec/Planned Work 선병합, 보완 Work의 실제 검사·독립 verifier/reviewer 및 trusted develop 병합 뒤에만 그 실제 first-parent merge M을 단일 E1으로 한 번 고정합니다. 원 Spec/세 Implemented Work의 네 canonical blob·승인/static/evidence와 E0 실패·frozen NUL 입력을 보존하고, 이 새 승인만 원 Closure 전체 검증의 재개 기준을 E1으로 전향 보완합니다. Work candidate의 actual 세 merge/전체 union 진단은 정식 preparation이나 추천 통합 Pass가 아닙니다. Successor own Closure는 clean E1에서 자기 승인 검사와 원 actual preparation의 세 merge·scope·targets·literal recipe·전후 source/control identity 인계를 검증해 별도 source-free Reviewed PR로 먼저 완료합니다. 그 Reviewed 병합 뒤 원 추천은 같은 E1에서 원 전체 recipe·actual Work 하한·명시 검사·별도 integration/manual 및 독립 aggregate 검증/리뷰를 마쳐 별도 Closure합니다. 원 결과에는 E0 실패·반환/실행0·새 승인·actual M/E1·successor Reviewed ref·새 실제 결과를 구분합니다. E0 overlay·완료 artifact reset·과거 Pass의 통합 성공 복사·범용 reset API·임의 최신 develop/E2 선택은 허용하지 않습니다. 실제 provider·공유 DB 적용·배포·기능 활성화는 기존 별도 실행 승인 경계를 유지합니다.

Approved [공지·문의 Closure workflow 복구](../specs/features/support-closure-workflow-recovery/spec.md) R1–R6는 원 `user-announcements-and-feedback`의 E0 `e38a6dcffe1755218849711d981cf0ed21a1378d`에서 실제 여섯 Work·177-path union을 준비하다 PostgreSQL CI의 H33→H34 역사와 H36 endpoint 연결을 거부해 preparation이 exit1이고 recipe 반환·실행이 0개인 실패만 다룹니다. 이 successor의 새 명시 승인·Approved Spec/Planned Work 선병합과 보완 Work의 실제 검사·독립 verifier/reviewer·trusted develop 병합 뒤에만 그 Work의 실제 first-parent merge M을 E1으로 한 번 고정합니다. 원 Spec·여섯 Implemented Work의 일곱 canonical blob·승인/static/evidence, E0와 실패/0-command·Work별42/59/16/45/21/1 및177-path 입력을 보존합니다. 새 승인은 이 원 Closure 전체 검증·AC11의 재개 기준만 E1으로 전향 승계하며 Work candidate union 진단은 정식 preparation이나 제품 통합 Pass가 아닙니다. Successor own Closure는 clean E1에서 자기 승인 검사·recipe와 원 real preparation의 actual6M·scope·targets·literal recipe·전후 source/control identity 인계를 확인해 별도 source-free Reviewed PR로 먼저 완료합니다. 그 Reviewed 병합 뒤 원 feature는 같은 E1에서 원 전체 recipe·명시 Auth/production 검사·실제 Web/두 OS·AC11 통합과 독립 aggregate 검증/리뷰를 마쳐 별도 Closure합니다. 복구 중 원 일곱 artifact는 byte-identical하며 정상 원 Closure에서만 lifecycle과 새 aggregate 결과를 기록합니다. E0 overlay·완료 artifact reset·임의 최신 develop·E2 선택과 과거 Pass의 E1 통합 성공 복사는 허용하지 않습니다. 실제 Discord 채널/webhook/secret·운영 capability·공유 DB migration/grant·배포/enable은 기존 별도 execution 승인 경계를 유지합니다.

Approved [네이버 보강 Closure workflow 복구](../specs/features/naver-enrichment-closure-workflow-recovery/spec.md) R1–R6는 원 `naver-direct-place-enrichment`의 E0 `56833fe5c1c8dce4769cf409f1b860b8546f914d`에서 PostgreSQL workflow의 등록된 두 역사 관계를 묶어 판정하다 preparation이 실패하고 recipe 반환·실행이 0개인 경우만 다룹니다. 이 successor의 명시 승인·Approved Spec/Planned Work 선병합과 보완 Work의 실제 검증·독립 verifier/reviewer·trusted develop 병합 뒤에만 그 실제 first-parent merge M을 E1으로 한 번 고정합니다. 원 다섯 Spec/Implemented Work blob·승인/static/evidence와 E0 실패·263-path 입력을 보존하며 이 새 승인만 원 Closure 전체 검증·AC13 재개 기준을 E1으로 전향 승계합니다. Work candidate의 전체 union 진단은 정식 preparation이나 제품 통합 Pass가 아닙니다. Successor own Closure는 clean E1에서 자기 승인 검사와 원 real preparation의 actual 네 merge·scope·targets·literal recipe·전후 identity 인계를 확인해 별도 source-free Reviewed PR로 완료합니다. 그 Reviewed 병합 뒤 원 feature는 같은 E1에서 원 전체 recipe·V31 독립 검사·Backend→Native 명시 통합과 독립 검증/리뷰를 마쳐 별도 Closure합니다. E0 overlay·완료 artifact reset·범용 예외·임의 최신 develop/E2 선택은 허용하지 않고, 준비 성공·과거 Pass를 원 E1 실행 Pass로 복사하지 않습니다. 실제 provider/cloud/공유 DB·배포·활성화는 기존 별도 실행 승인 경계를 유지합니다.

Approved [GoCD package baseline 복구](../specs/features/gocd-closure-package-baseline-recovery/spec.md) R3/R4는 원 `adopt-gocd-delivery`의 E2 `f4c99b53ec5a2740335eabc728e083258cbde945`에서 실제 preparation이 여섯 Work·source union 110개·17개 recipe를 반환하고 recipe 명령은 0개 실행한 뒤, 명시적 `bash infra/gocd/build/tests/package-smoke.sh` 한 호출이 `25 !== 22`로 exit 1인 실패만 다룹니다. 이 successor의 명시 승인·Approved Spec/Planned Work 선병합과 보완 Work의 실제 검증·독립 verifier/reviewer·trusted develop 병합 뒤에만 그 실제 first-parent Work merge M3를 E3로 한 번 고정합니다. 원 E0/E1의 preparation 실패·recipe0과 E2의 preparation 성공·recipe0·explicit package1회 실패, 원 Approved Spec/여섯 Implemented Work의 exact 일곱 blob·approval/static/evidence 및 V25/CodeBuild recovery의 canonical Reviewed artifacts와 실제 merge `49f698c7b98f0dbd8d3d38918121118df4b67291`/`61d621f324d626b0737c19c6789085264c109f99`를 보존·대조합니다. 이 새 승인만 선행 두 successor와 원 AC11/AC12의 재개 ref 중 이번 explicit 실패의 기준을 E3로 전향 승계합니다. Successor own Closure는 clean E3에서 자기 승인 검사·recipe와 원 real preparation의 actual merges/scope/targets/원 recipe·전후 identity 인계를 확인해 별도 source-free Reviewed PR로 완료합니다. 그 Reviewed 병합 뒤 원 GoCD가 같은 E3에서 원래 전체 recipe·actual Work 하한·명시 검사·timing·별도 integration/manual과 독립 검증/리뷰를 마쳐 별도 Closure합니다. 과거 Work나 own preparation Pass를 원 E3 통합 Pass로 복사하지 않습니다. E2 overlay·완료 artifact reset·범용 reset API·임의 최신 develop 선택은 허용하지 않으며 E3 이후 다른 실패/develop 전진은 E4 선택·범위 확대 권위가 아닙니다. 실제 bootstrap·배포·복원·activation은 계속 별도 Approved execution입니다.

Approved [GoCD PostgreSQL V25 연결 복구](../specs/features/gocd-closure-postgresql-v25-recovery/spec.md) R3/R4는 선행 CodeBuild 이력 복구 Work의 실제 M1=E1 `c9b48ca87c2ef03ef1b5ff754ab0c0863aca6845`에서 원 GoCD `prepareClosure`가 등록된 V25 endpoint 연결을 거부하고 own/original recipe 명령을 각각 0개 실행한 실패만 다룹니다. 이 successor의 Approved Spec/Planned Work 선병합, 보완 Work의 실제 검증·독립 verifier/reviewer·trusted develop 병합 뒤에만 실제 first-parent merge M2를 E2로 한 번 고정합니다. 원 E0 실패/0-command·원 Spec/여섯 Work의 exact 일곱 blob과 선행 recovery의 E1 Spec/Implemented Work·approval/static/evidence·실패 로그를 보존·대조합니다. 이 새 승인만 아래 선행 recovery R3/R4·AC4 및 원 GoCD AC11/AC12의 재개 ref를 E2로 전향 승계합니다. 새 successor own Closure는 clean E2에서 자기 승인 검사와 두 선행 feature 각각의 실제 preparation/recipe·identity 인계를 확인해 별도 source-free Reviewed PR로 완료합니다. 그 Reviewed 병합 뒤 선행 recovery가 같은 E2에서 자기 recipe·AC4를 실제 검증해 별도 Closure하고, 그 Reviewed 병합 뒤 원 GoCD가 같은 E2에서 원래 전체 recipe·실제 Work 하한·명시 검사·timing·별도 integration과 독립 검증/리뷰를 마쳐 별도 Closure합니다. 기존 기록에 E0/첫 실패·선행 승인/M1/E1/새 실패·새 승인/M2/각 Reviewed ref/E2를 구별합니다. E1 overlay·기존 artifact reset·소급 Pass·일반 reset API는 허용하지 않으며 E2 이후 다른 실패나 develop 전진은 E3 선택·범위 확대 권위가 아닙니다. 실제 bootstrap·배포·복원·activation은 계속 별도 Approved execution입니다.

Approved [GoCD Closure CodeBuild 역사 복구](../specs/features/gocd-closure-codebuild-history-recovery/spec.md)의 R3/R4는 `adopt-gocd-delivery`의 E0 `1cf72a0772fe10c219aab805639b9a0570d18635`에서 다섯 workflow의 historical/CodeBuild 연결 묶음 판정 때문에 preparation이 recipe를 반환하지 않고 recipe 명령을 0개 실행한 실패만 다룹니다. Successor Approved Spec/Planned Work 선병합과 보완 Work의 실제 검증·독립 verifier/reviewer·trusted develop 병합 뒤 그 Work의 실제 first-parent merge M1을 E1으로 한 번 고정할 수 있습니다. Main과 독립 역할은 E0 실패 로그·0-command와 원 Approved Spec/여섯 Implemented blob·승인/static/evidence 보존을 확인합니다. Successor own Closure는 clean E1에서 자기 승인 검사와 원 `prepareClosure`의 실제 merge refs·scope·targets/recipe·identity 인계를 검증해 별도 source-free Reviewed PR로 완료합니다. 그 Reviewed 병합 뒤 원 GoCD Closure가 같은 E1에서 전체 recipe·실제 Work 하한·명시 검사·timing·별도 integration을 fresh 수행하고 독립 검증·리뷰 후 별도 완료합니다. 원 Verification Results에 E0/실패·새 승인/보완 merge/Reviewed ref·E1을 구분해 연결합니다. 이 named 조건만 [고정 E 계약](../specs/features/harness-closure-source-impact/spec.md)과 원 AC11/AC12의 재개 기준을 전향 보완합니다. E0에 checker를 overlay하거나 과거 Pass를 E1 실행 결과로 복사하지 않으며 E1 이후 다른 실패·develop 전진에 E2를 선택하거나 예외를 반복하지 않습니다. 일반 E-reset API·다른 named 복구나 실제 bootstrap·배포·복원·activation 권위로 확장하지 않습니다.

Approved [Production V22 provisioner 복구](../specs/features/production-v22-provisioner-support-recovery/spec.md) R3/R4는 `production-apple-login-connection`의 E0 `bde38c059630543fc07f8458e5bef8e68a1eeb2e`에서 preparation 3개가 성공한 뒤 첫 explicit source checker가 support SHA 불일치로 exit1이고 나머지 11개가 Not run인 실패만 다룹니다. 이 successor의 Approved Spec/Planned Work 선병합과 보완 Work의 실제 검증·독립 verifier/reviewer·trusted develop 병합 뒤, 그 Work의 실제 first-parent merge M1을 E1으로 한 번 고정할 수 있습니다. Main과 독립 역할은 원 Approved Spec/Implemented Work의 exact blob·승인/static/evidence 및 E0 실패 로그를 보존·확인합니다. Successor own Closure는 clean E1에서 자기 승인 검사와 원 `prepareClosure`의 recipe/identity 인계를 확인하여 별도 source-free PR로 완료합니다. 그 Reviewed 병합 뒤 원 Apple Closure가 같은 E1에서 원래 preparation·explicit 12개·integration/manual 전체를 fresh 실행하고 독립 검증·리뷰 후 별도 완료합니다. 원 기록의 기존 필드에 E0/실패·successor 승인/보완 merge/Reviewed ref·E1을 구분해 연결하며, 원 계약·승인과 Work static/evidence는 보존합니다. 이 named 조건만 [고정 E 계약](../specs/features/harness-closure-source-impact/spec.md) R1/R2와 원 Apple AC4의 재개 기준을 전향 보완합니다. E0에 새 checker를 overlay하거나 과거 결과를 E1 Pass로 복사하지 않으며, E1 이후 다른 실패·develop 전진에 E2를 선택하거나 예외를 반복하지 않습니다. 기존 workflow 복구 예외·일반 reset API·최신 shipping source 수용 또는 AWS 실행 권위로 확대하지 않습니다.

한정된 예외는 Approved [workflow Closure 복구](../specs/features/harness-closure-workflow-recovery/spec.md)의 R3/R4입니다. `ci-post-merge-validation-reuse`의 E0 `be15ad26b0dbcb1cd985be078cb5f989cb9b6168`에서 등록된 workflow 역사 조합 때문에 준비 결과가 반환되지 않고 recipe 명령을 0개 실행한 실패만 다룹니다. 해당 보완 Work가 독립 검증·리뷰 뒤 trusted develop에 병합되면 그 실제 merge를 E1로 한 번 고정할 수 있습니다. Main과 독립 verifier/reviewer는 실패 로그·0-command 사실, 기존 Spec 및 세 Implemented blob·원래 approval/static/evidence 보존을 확인하고 기존 Verification Results에 E0/사유/새 승인·Work merge/E1을 기록합니다. E1의 clean source/control/lockfile에서 원래 전체 승인 recipe와 별도 integration을 수행하며 전후 identity를 확인합니다. 이후 E1은 고정되고 다른 오류는 예외 반복이나 등록 확장이 아니라 중단 사유입니다. 과거 결과를 E1 Pass로 복사하거나 E0에 새 checker를 주입하지 않습니다. 이 named successor는 해당 AC14의 재개 기준만 전향 대체하며 일반 develop 전진·진행 중 검사·다른 feature에 적용할 reset 권위나 자동 API는 아닙니다. 원래 AC13의 자연 CI 확인과 source-free 완료 문서 gate는 유지합니다.

[앱 입력 동일성 successor](../specs/features/ci-application-input-equivalence/spec.md)의 R6/ADR 0033은 원 `ci-post-merge-validation-reuse` R6/R7의 cross-run 전체 tree 조건과 연결된 AC13/AC14의 향후 운영 근거만 앱 입력 equality로 대체합니다. 원 E1과 Spec/세 completed Work·approval·검증은 유지하고 새 구현은 successor의 별도 fixed E에서 검증합니다. Successor의 Reviewed Closure 뒤 원 Closure는 원 E1의 근거와 successor의 exact approval/Work merge/Reviewed ref·새 자연 exact 관측을 구별해 연결할 수 있습니다. 기존 exact 0건을 소급 성공으로 바꾸거나 원 E1을 재고정하지 않으며 일반 lifecycle 예외가 아닙니다.

Private `prepareClosure(root, specPath, temporaryOutput)`는 clean HEAD E의 실제 merge refs·NUL 범위·승인 targets와 literal argv 계획만 만듭니다. E가 관측한 develop의 trusted first-parent history에 있는지 확인하며 움직이는 remote ref와 HEAD의 재일치를 요구하지 않습니다. Main은 E의 source/control/lockfile에서 명령을 실행하고 전후 `assertPreparationIdentity`로 immutable E와 작업공간·입력 정합성을 확인합니다. Application command의 `PINPOP_ROOT_DIR` 제거와 fixed env/force를 유지합니다.

E에서 승인 targets와 실제 live Work 하한, no-marker full·명시적 검사·timing·별도 integration/manual을 실제 완료합니다. 독립 verifier/reviewer는 필요한 목록과 실제 로그를 대조하며 실패·누락·중단·미확인 결과를 Pass로 승인하지 않습니다. 필요한 검사는 같은 E에서 보완합니다. 새 receipt/schema/parser나 성공 캐시는 만들지 않습니다. 개별 검사의 등록된 policy fixture 재사용은 아래 규칙을 따릅니다.

실제 Pass 뒤 source-free Closure PR을 작성합니다.

- Live Work 전부를 Implemented에서 Merged로 전환하며 실제 first-parent Merged ref, 정확한 Implemented blob, Planned parent, 승인 static contract·scope·dependency 순서를 확인합니다. Frozen Superseded와 기존 Work 근거는 변경하지 않습니다.
- Spec은 Approved에서 Reviewed로 전환합니다. Implementation ref, Verification Results Base ref와 review Base/Implementation ref는 E이며 실제 verifier/reviewer actor·시각을 기록합니다.
- Final invocation은 관측한 D를 한 번 고정하고 V는 `merge-base(D, HEAD)`입니다. E는 V의 ancestor이며 D의 trusted first-parent history에 있어야 합니다. A의 canonical 완료 artifact와 E snapshot이 충돌하면 문서/계보 오류로 차단하며 E 재검증으로 복구하지 않습니다.
- 최종 local `harness:check`와 CI의 공통 preparation·policy는 현재 네 dataset, source-free·단일 feature, 완료 문서의 형식·승인·참조·계보·불변성·secret/content와 candidate identity를 새로 확인합니다. 역사적 계약/참조는 E에서 해석합니다. Historical targets/Work union은 계보·scope 확인에만 사용하고 앱·policy fixture·timing·integration 실행 계획에 다시 합치지 않습니다. 이들을 위한 install도 선택하지 않습니다. CI의 최종 계획에서도 application lane을 생략하며 final `harness`가 policy와 그 skip 결과를 집계합니다.

Final 자동 gate는 E의 독립 역할 확인을 신뢰하며 명령 실행·결과 진위·전체 수행을 자동 증명하지 않습니다. E 기록은 최신 D 전체의 제품 검증 결과가 아닙니다. 이후 source PR의 통합 책임, 직접 `harness:full`, Work/small 검증과 high-risk execution 승인/preflight는 유지합니다. 과거 Reviewed/terminal artifact를 소급 수정하지 않습니다.

### Approved Validation Targets

Validation contract: spec-impact-v1

새 spec의 `## Verification Plan`은 위 exact marker와 `Phase | Work ID | Targets` 표 하나를 가집니다. 모든 live Work ID의 `work` row와 `closure | N/A` row 하나를 선언합니다. Targets는 `backend, frontend, harness, native, repository, shared, web` 중 sorted-unique comma-space CSV이며 `none`은 단독으로 추가 검사가 없음을 뜻합니다. Superseded/unknown/중복/누락 row, malformed marker/table/CSV는 실패합니다. Fenced example과 prose command는 실행 권위가 아닙니다. Draft의 미완성 표는 실행할 수 없고 Ready 이상은 완전한 표가 필요합니다.

Work는 자신의 row와 frozen current-diff 하한을 합칩니다. Closure의 E 준비는 모든 live row, closure row와 각 Work merge `M`의 `M^1..M` 실제 source 하한을 합칩니다. 표는 자동 하한이나 Path scope를 줄이지 못합니다. Spec/reapproval은 형식과 graph만 확인하며 execution routing은 유지합니다. 완료된 Closure final은 위 완료 문서 gate를 따릅니다.

| Target | Fixed baseline |
| --- | --- |
| harness | Full lifecycle/corpus/parity/policy depth, application 없음 |
| shared | Literal Shared tsc, 전체 Shared suite, bare export probe, 강제 Web/Native typecheck |
| web | Web lint/typecheck/build/runtime tests |
| native | Native typecheck/runtime tests |
| backend | `pnpm run be:check` package aggregate |
| frontend | Forced `frontend:verify`, 미포함 필수 export probe 보존 |
| repository | Full depth 및 Frontend/Backend aggregate |

Closure의 E 준비에서 R7 focused Shared 및 적격 export-only merge는 `shared + web + native`, R7 자산·non-fixture JSON·나머지 Shared src/non-src와 Design System은 `frontend`, Backend source/test는 `backend`가 하한입니다. Harness/control은 필요한 policy를 선택하고 workspace·infra는 ADR 0027의 등록된 내용·소비자로 선택합니다. 미등록 경로·설정은 전체 실행 대신 검사 등록 누락으로 실패합니다. 별도 manual/integration AC도 E에서 검증합니다.

Closure의 Approved static contract, trusted first-parent M, Planned parent와 dependency 확인 뒤 live Work별 changed paths를 한 번씩 NUL로 freeze합니다. Work artifact를 제외한 실제 source는 immutable Path scope 안이어야 합니다. E 준비에서는 merge parent/merge와 E에 같은 Shared representation 판정을 적용해 중간 변경·복원도 검사 하한에 반영합니다. 넓은 Path scope와 unrelated history는 선택 권위가 아니며 final에서는 이 source union으로 검사를 재실행하지 않습니다.

이 bounded merged-Work enumeration은 [ADR 0020](../decisions/0020-harness-spec-scoped-validation.md)의 새 history 예외입니다. 추가 refs, target table, NUL datasets와 최종 plan은 기존 control hash/identity guard에 결속됩니다. Exact-base no-marker Approved 계획의 explicit 검사는 보존하고 opt-in은 material reapproval로 처리합니다. Base-existing no-marker Draft/Ready는 모든 source에서 byte-identical할 때만 inert corpus로 보존하며 최초 승인 권위가 아닙니다. Marker 삭제로 legacy로 돌아갈 수 없고 completed Work/static evidence, Reviewed와 terminal history는 재작성하지 않습니다.

## Roles

- Planner: read-only로 Ready contract와 merge-safe work plan을 제안합니다.
- Main agent: 승인된 범위에서 구현하고 artifact를 기록합니다.
- Verifier: AC, command evidence, diff와 exact refs를 독립 검증합니다.
- Reviewer: contract/high-risk work와 closure의 경계, regression, residual risk를 독립 검토합니다.

Main은 focused feedback, Verifier는 담당 검사/AC와 실제 로그, Reviewer는 계약·검사 충분성과 gap을 확인합니다. 모든 역할에 전체 suite를 일괄 요구하지 않습니다. 한 invocation의 같은 명령/install을 합치고 등록된 policy fixture만 재사용합니다. Work의 final 검사는 실제 실행하며 Closure는 위 E 검증과 완료 문서 gate의 책임을 따릅니다.

Planner/verifier/reviewer subagent는 tracked file을 수정하지 않습니다. Actor, timestamp와 result는 main agent가 committed artifact에 기록합니다. Approver, verifier, reviewer의 독립성 규칙을 유지합니다.

## High-risk Execution

Terminal high-risk 외부 상태 변경은 Reviewed closure 뒤 별도 execution record를 사용합니다. 아래 Paid work pilot만 승인된 Work 중 별도 경로를 사용합니다. 별도 activation 이후의 dev routine CD에는 아래 좁은 successor가 적용됩니다.

```text
Prepared -> Approved -> Executed | Failed | Cancelled
```

- Prepared record는 target, scope, exact command, precondition, rollback, verification과 secret boundary를 고정합니다.
- 독립 command review와 human execution approval을 같은 snapshot에 기록한 뒤 `develop`에 merge합니다.
- 일반 Terminal의 current `Approved`는 현재 snapshot의 승인·검토 metadata, 역할 분리, 시간 순서, 참조 spec과 result placeholder를 검증합니다. Local·PR·병합 push 모두 선행 `Prepared` commit의 존재·first-parent 위치·내용·commit 시각을 요구하지 않으므로 Approved만 남은 squash도 같은 기준으로 검사합니다. 실제 검토·변경 후 재검토·exact snapshot의 human 승인은 기존 역할 책임이며 자동 검사는 그 진위나 과거 Prepared와의 동일성을 증명하지 않습니다. Current `Prepared`의 review/reset/history와 Paid work pilot의 별도 준비·승인 검사는 유지합니다. Base에 기록이 있고 base/current 중 하나가 `Paid work pilot`이면 profile 불일치를 거부한 뒤 일반 Approved 분기를 적용합니다.
- 실행 전 `validate-executions.sh --require-merged-approved <path>`가 clean `HEAD == origin/develop`의 exact Approved record를 확인합니다.
- 같은 승인 범위와 Preconditions 아래 exact command를 같은 execution ID로 순차 재시도할 수 있습니다. 환경·로그인 오류나 개별 실패만으로 승인을 소진하거나 즉시 Failed로 닫지 않으며, 최종 종결 전까지 Approved record와 result placeholder는 byte-identical하게 유지합니다. 시도별 승인·PR·새 ID나 전역 횟수 상한은 요구하지 않습니다.
- 목적·대상·권한·영향 범위를 유지하는 환경 준비·복구는 필요한 명령으로 수행하고 사전 열거·별도 재승인을 요구하지 않습니다. 매 실제 주 명령 시도 전에 기존 merged gate와 승인 내용·Preconditions를 확인하고 실제 실행 코드·관련 의존성을 검토·승인된 내용과 기존 Git 이력·lockfile 등으로 비교합니다. 무관한 develop 전진만으로 재승인하지 않으며 실행 내용·대상·권한·영향 범위 변경은 기존 승인 절차를 따릅니다.
- 이전 호출의 종료는 기존 결과나 상태로 확인합니다. 실제 진행 중 작업이나 불명확한 부분 효과가 있으면 확인·정리한 뒤 중복 적용 없이 재시도할 수 있는지 판단합니다. 기존 누적 비용·호출 한도·기한과 명령별 제한은 시도마다 초기화하지 않고, 이미 성공한 작업을 새 목적·대상으로 반복하지 않습니다.
- 최종 결과 PR 하나에 전체 시도·복구·실제 실행자·잔여 영향을 기존 sanitized evidence로 요약합니다. 첫 주 명령 시작, 최종 결과 확정 시각과 마지막 실제 주 명령 실행자를 기록하며 성공은 Executed/Pass/0, 한 번 이상 호출 후 성공하지 못한 채 종결하면 Failed/Fail입니다. Failed는 마지막 실제 종료 코드 또는 복구 불가능한 경우에만 Unknown을 기록하고 그 이유·확인된 영향·남은 불확실성·후속 조치를 기존 결과 section에 남깁니다. 주 명령 미호출 취소만 Cancelled/Not run/N/A이며 자세한 metadata 기준은 `docs/executions/README.md`를 따릅니다.
- 작업별 승인에 명시된 one-shot·재시도 금지·더 좁은 한도는 유지합니다. 신규 record에 삭제된 전역 1회 제한을 관성적으로 복사하지 않습니다. Validator는 snapshot과 artifact를 검사하며 호출 횟수 소비나 실제 외부 작업의 반복 안전성을 자동 보장하지 않습니다.
- terminal execution record와 그 Approved immutable fields는 변경할 수 없습니다.
- `Review result: Owner override`인 historical high-risk spec은 새 실행 권위가 아닙니다. 새 외부 실행에는 independent Pass successor가 필요합니다.

### Local Developer DB Migration

[개인 로컬 DB 적용 successor](../specs/features/local-developer-db-migration/spec.md)는 trusted developer workstation의 **local Unix Docker daemon과 명확한 개인 개발 프로젝트/DB**에서 이미 Reviewed·병합된 호환 forward migration을 적용하는 일상 작업에 한해 별도 execution record와 매번의 human execution approval을 요구하지 않습니다. 이 예외는 `naver-direct-joint-practical-enrichment`의 실제 V36 apply 승인 요구 중 같은 개인 local 적용만 전향 대체합니다. 기존 Reviewed spec/work/review·accepted ADR·과거 실행/승인 기록은 수정하지 않으며 새 SQL 작성·변경의 spec/work/closure gate는 유지합니다. 공용 장소 cache를 쓰는 개인 local project와 여러 사람이 사용하는 공유 서비스 DB는 다릅니다.

적용 전 대상·이력/checksum을 확인하고 API/Worker의 새 접수·처리를 멈춥니다. 진행 중 job·대기 delivery·부분 적용 미확인이 있으면 기존 절차로 먼저 확인하며 백업과 백업 읽기 검사를 마칩니다. 적용 후 기존 이력과 정확한 신규 version/script/checksum, 행·ACL·epoch·volume·권리·quota·UNKNOWN 비용 보존, 같은 서버의 health/readiness를 확인합니다. 실패 시 상태·불확실성을 남기며 자동 초기화/복원이나 이력 보정으로 성공을 만들지 않습니다. Secret/민감 백업은 ignored private 파일로만 관리합니다.

원격 Docker·공유 서비스/dev/prod/cloud DB, destructive/noncompatible migration, down/clean/repair/reset/자동 restore, credential·role/IAM·별도 grant 변경, provider 호출과 권리/예산 확대는 예외 밖입니다. 기존 승인 절차와 사용자 앱 동작에 의한 로컬 수집 경계를 유지합니다. Work/Closure의 source 검증과 Reviewed closure 이후 사용자 요청에 따른 실제 local 적용 결과를 구분합니다. 현재 V35 frozen helper와 V36 one-off 재기동 한계는 [공유 보강 runbook](../runbooks/shared-place-enrichment.md#v36-개인-로컬-db-적용)을 따릅니다.

### Dev Routine CD

[ADR 0032](../decisions/0032-gocd-dev-delivery-authority.md)과 Approved `adopt-gocd-delivery` R1–R5는 **활성화한 dev app 배포에 한해** 매 배포 Terminal execution-record 승인 의무를 전향 대체합니다. Source/Work/Closure는 여전히 develop을 base로 하며 모든 Work와 독립 검증 뒤 Reviewed closure를 먼저 병합합니다. Bootstrap·IAM·고정 edge 전환·복원 리허설·activation·controller/role/target/정책 변경에는 기존 merged Approved Terminal record와 exact command를 요구합니다. W1 또는 이 문서의 병합만으로 CD가 활성화되지 않습니다.

그 후 고정 C의 PR provenance·운영자 선언·exact latest CI를 통과한 stage PR merge가 범위 안의 routine 배포 승인 지점입니다. 매 배포 execution-record PR이나 GoCD 승인 버튼을 추가하지 않습니다. GitHub 병합 자체, branch tip 또는 검사 표시 이름은 권위가 아닙니다. Main과 release/ECS 운영 배포는 이 흐름의 대상이 아닙니다.

Immutable activation의 S3 VersionId/hash와 `POLICY#dev/ACTIVATION`의 enabled/revoked/generation, 승인된 dev/account/resource/role/C 및 repository binding을 매 mutation 경계에서 확인합니다. Repository mode는 unprotected이며 branch protection/ruleset/서버측 required check를 전제하거나 조회하지 않습니다. C는 승인된 exact commit/hash와 신뢰된 관리 서버의 파일 쓰기 권한으로 고정합니다. Runtime은 POLICY와 repository 설정에 쓰기 권한이 없고 pause는 별도 STATE에 기록합니다. 강한 일관성 read·현재 PR/CI·pause/claim·일회 admission·compatibility 검증은 고정 controller의 후속 구현 책임이며 activation schema/policy의 local Pass만으로 대체하지 않습니다.

허용 범위는 고정 ECR/S3 산출물 게시, drain, 호환 migration, app runtime 교체·검증, 기존 smoke 세션 갱신/그 Secret 저장, 고정 static Function code 게시, 호환되는 application-only 복구입니다. Terraform·distribution topology·DB down/reset/repair/clean·비호환 migration·새 capability/legal/Secret-key·production은 별도 절차입니다. U-S-jun과 명시적 `monthlyCostPolicy=no-cap`을 고정하며 기존 provider/request/job cap은 유지합니다. Runtime evidence는 S3에 기록하고 과거 terminal 문서는 수정하거나 다시 열지 않습니다.

GoCD 관리자·Server/Agent 실행부·privileged host·C는 신뢰 대상입니다. Guard는 정상 C 경로의 policy 검증이며 IAM이 PR/CI admission을 매 요청 검증하거나 침해된 trusted 실행부의 AWS 직접 호출까지 막는다고 주장하지 않습니다. GitHub 조회와 AWS mutation 사이 원자성, poll 사이 모든 ref 변조 검출도 보장하지 않습니다. 기존 Terminal·Paid work pilot·MapTiler Work-session과 historical artifact는 이 dev 예외 밖에서 그대로 유지합니다.

[ADR 0041](../decisions/0041-gocd-stage-bound-delivery-tools.md)의 optional `deliveryTools.mode=stage-source`는 위 고정 C의 넓은 source byte parity와 반복 도구 갱신에만 successor를 적용합니다. 최초 Reviewed source의 bootstrap B 설치·현재 상태 수입·activation은 별도 Terminal이며 기본 비활성입니다. 이후 B가 기존 PR/운영자·exact CI·FIFO/claim을 통과한 stage S에서 T=S를 파생하고 실제 intake/dispatch/package/deploy·host 도구를 그 immutable snapshot에서 실행합니다. Job material·보호 provider/권한·대상 기준은 B로 유지하며 실행 중 T를 후속 branch tip으로 바꾸지 않습니다. 매 승격의 C 선정·해시 등록·execution-record PR·GoCD 승인 버튼은 없습니다. B/T는 모두 기존 privileged 신뢰 영역이며 새로운 IAM·target·key·capability/legal·인프라·비호환 DB 권위를 만들지 않습니다. B protocol/권한/target·CI 설치/provider 변경은 별도 절차이고 legacy activation·과거 완료 근거는 유지합니다.

### Paid Work Pilot

`Paid work pilot`은 governance의 Reviewed 병합, consuming Approved spec의 `Paid pilot work items` opt-in과 정확히 한 Planned Work, merged Approved pilot record 및 별도 human 승인이 있을 때만 허용합니다. `docs/executions/README.md`의 candidate gate·공통 장부·supervisor를 사용하며 기존 Terminal과 MapTiler Work-session 계약은 별도로 유지합니다.

- `docs/executions/paid-work-pilot.template.md`에 `Execution profile: Paid work pilot`, Work ID, trusted Work base B, clean candidate C와 Pilot Contract를 고정합니다. Reviewer가 기존 zero-call 계약과 opt-in의 충돌, runner/adapter/dependency 전체와 계정 eligibility·retention·상한을 검토합니다.
- Command-reviewed Prepared record를 먼저 trusted develop에 병합하고, 그 exact snapshot에 대한 human 승인을 별도 Approved record PR로 병합합니다. 승인 전후 불변 필드·JSON contract는 같아야 합니다. 이 record PR들은 source 변경을 포함하지 않습니다.
- 유료 pilot을 실행하지 않기로 결정하면 이 profile에 한해 병합된 command-reviewed `Prepared -> Cancelled` 직접 전이를 별도 결과 PR로 기록할 수 있습니다. `Execution approval: Pending`, 승인자·승인시각·승인근거·Approval commit·Started at·Exit code는 모두 `N/A`, `Result: Not run`입니다. 실제 취소 결정자와 UTC `Finished at`, 구체적인 sanitized result reference/네 결과 section을 기록합니다. 독립 verifier/reviewer는 사용자 결정, 주 명령·pilot 장부 등록·유료/data/cleanup dispatch 0건 및 기존 비용·claim 잔여 영향을 확인합니다. 불명확한 효과는 Pass가 아니며 이 전이는 호출 권한이나 W1 실측 완료 근거를 만들지 않습니다. 일반 execution과 기존 승인 후 취소 경로는 그대로 둡니다.
- record의 절대 경로 `nodePath`로 `paid-pilot-contract.mjs gate . <record> origin/develop`을 실행해 trusted develop의 승인과 HEAD=C·clean·Work scope·runtime/manifest identity를 확인합니다. 키를 읽거나 provider에 연결하지 않고 exact command만 출력합니다. 실제 명령도 같은 절대 Node 경로의 `paid-work-pilot.mjs run`이며 gate를 다시 실행한 뒤 supervisor가 키를 읽습니다.
- Operator는 승인된 격리 pilot-control PostgreSQL에 control schema와 record를 한 번 준비합니다. `register`는 같은 record를 덮어쓰지 않습니다. `run`은 등록 누락·장부 손실·identity 충돌·동시 claimant를 거부합니다. 계정당 active pilot과 record 전체 예산을 같은 PostgreSQL CAS로 예약하고 crash/UNKNOWN을 자동 인계하지 않습니다.
- 기본 실행 3600초·cleanup 300초를 개별 record의 유한 값으로 정합니다. 모든 data/control/cleanup 호출을 사전 예약하고, 실행 기한에는 새 workload를 닫고 local abort·remote cleanup을 수행합니다. 종료 미확인은 점유·예약 비용과 함께 남겨 다음 pilot을 막습니다. 측정 순서는 C의 선언적 plan을 parent가 해석하고, 별도 adapter Worker가 멈춰도 parent supervisor가 기한을 감시합니다.
- Captured credential의 실제 계정·plan·quota·profile을 승인된 read-only 조회 또는 reviewed binding으로 확인합니다. 수동 SIGHUP은 drain checkpoint에서만 key/account를 다시 확인하며 계정별/record 전체 예산과 최초 기한을 유지합니다. 429 자동 계정 전환, 무승인 복수 Apify Personal Account, 유료 전환·충전은 허용하지 않습니다.
- Manifest는 repository 밖의 digest 고정 allowlist입니다. 사전 권리 거절에는 identity/data provider 호출 0, public acquisition 뒤 비공개/불명에는 downstream/cache 0입니다. 원문은 supervisor의 transient memory와 승인된 adapter에만 전달하고 영수증에는 stage·횟수·시간·비용 상한·결과만 기록합니다.
- Terminal metadata와 immutable Approved fields는 기존 기준을 유지합니다. Protocol/필수 정리까지 끝난 경우에만 Executed/Pass이며 sample 오류나 개선 없음 자체는 실패가 아닙니다. 결과 record가 develop에 병합된 뒤 consuming Work verifier가 실제 AC 근거를 확인합니다.

W1의 version 2는 `paid-work-pilot-async-job-admission`의 Reviewed merge까지 Work base B에 있어야 한다. Consumer는 `async-extraction-capacity/measure-extraction-job-baseline` 하나이며 v1 record를 자동 전환하지 않는다. 35개 이상 canonical source의 500-offer 기본 계획, 20회 calibration/480회 본측정, 10 POST/20 outstanding·Worker1·Actor1 및 HTTP Apify1/Gemini1/Kakao2를 구분한다. 두 private-IPC JVM과 실제 HTTP별 CAS, 독립 Actor hold/비용·public handoff, monotonic open-loop/UTC-hour quota·기한·UNKNOWN은 실행기와 exact record에 결속한다. 계정·권리·개별 실행 승인과 terminal receipt 경계는 위 공통 규칙 그대로다. 실제 Java bridge·auth HTTP·live 결과는 consuming W1에서 검증한다.

[정리된 실패 표본 계속 진행](../specs/features/paid-pilot-settled-sample-continuation/spec.md)은 W1만의 선택 정책 `w1-continue-settled-samples-v1`이다. Exact Reviewed policy ref/hash와 Approved W1 R10/Work opt-in이 있어야 한다. Durable terminal, 실제 Worker ACK 반환의 sealed/quiescent 증거, per-Job HTTP/Actor/비용·cleanup 정리가 모두 모인 CAS 뒤에 다음 parent claim/provider grant를 허용한다. 제품 UNKNOWN은 실패 표본으로 유지하며 원격/권리/비용 불명·protocol/child 오류와 provider401/403/429는 계속 중단한다. 독립 bounded 결과/proof 수집과 hard-stop 후 기존 cleanup 기한 안의 이미 terminal인 결과 읽기는 다른 READY proof를 보존하지만 미수집을 성공으로 바꾸지 않는다. 기존105행·동시성·시간·비용 상한과 historical Failed/계정 claim은 유지하며 소비자 두 JVM 통합과 새 merged Approved 실행 기록을 별도로 요구한다.

### GoCD Build capacity successor


[GoCD 유효시간 여유 spec](../specs/features/gocd-time-budget-tolerance/spec.md)의 Reviewed source를 수동 적용한 이후에는 아래 초기 30초 proof 대신 시작·패키징·Stop 공통 60초를 사용한다. Build 진단 action은 원 시작/중지 기한 안에서 최대 180초이며, 정상 light idle의 증거 age만 만료되면 원 900초 시작 시각을 보존하고 실제 새 진단을 받는다. 작업/수요·dirty/조회 불명·process/boot/시각·권한/보류 변경의 reset/차단, 일회 발행·ACK 불명/Unknown·원 action 기록은 유지한다. 같은 successor의 운영 증거/predecessor 180초·운영 관측 전체 300초·새 admission 60초·일반 읽기 최대 30초는 해당 소비자에만 적용하며, 기존 발급분·쓰기/인증/replay·heartbeat·stage 전체 기한은 소급 연장하지 않는다. 기존 Reviewed artifact와 아래 초기 결정은 보존한다.

[Approved spec](../specs/features/gocd-build-on-demand/spec.md)과 [ADR 0040](../decisions/0040-gocd-build-capacity-authority.md)은 source Reviewed closure 뒤 사용자 수동 설치·enable한 exact Build lifecycle에만 반복 Start/Stop·고정 읽기 진단의 좁은 권위를 추가한다. 기존 `assertRoutinePolicy` app operation 표를 확대하지 않는다. Initial binding/HEAD CAS·IAM/Document 설치와 상시 가동 복귀는 사용자 수동 적용이며 이 기능에 별도 execution-record PR을 요구하지 않는다. 다른 Terminal/Paid work pilot 의무는 유지한다.

On-demand opt-in·POLICY generation·C/Controller·Build instance/profile/EBS/Agent·numeric Document version/hash를 결속하고, 부재/always-on만 legacy zero-call을 유지한다. 준비 전 package journal 금지, 단일 claim/FIFO·30초 heartbeat, 600초 기동/중지·900초 연속 유휴·30초 proof, Dispatched 뒤 read-only reconcile/Unknown 보존을 요구한다. Backup Draining은 CAS로 고정한 기존 claim만 완료시키고 Frozen/restore/실제 maintenance/pause/revoke는 새 발행을 금지한다. Source/local fixture Pass는 원격 적용·비용 절감 또는 앱 배포 성공이 아니다.

## Harness v2 Validation

Validation authority: current-diff-v2

Canonical public commands는 positional argument를 받지 않습니다.

| Command | Meaning |
| --- | --- |
| `pnpm run harness:quick` | common topology + changed shell/JSON/whitespace + changed parity/focused policy + secret |
| `pnpm run harness:scoped` | quick + current lifecycle/scope + current-diff application breadth |
| `pnpm run harness:full` | full corpus/parity/policy validation + forced repository aggregate |
| `pnpm run harness:check` | frozen current diff로 validation depth와 application breadth 자동 선택 |

각 invocation은 actual mode를 exact `mode=quick|scoped|full` 한 줄로 출력합니다. Exit은 `0=모든 선택 검사 Pass`, `1=검증/tool/ref/environment/safe-classification 실패`, `2=잘못된 public CLI invocation`입니다. 다른 diagnostic은 machine contract가 아닙니다.

### CI Validation Lanes

[ADR 0030](../decisions/0030-ci-validation-lane-separation.md)에 따라 기존 `Harness Check` workflow 안에서 `plan`, `harness_policy`, `shared`, `web`, `native`, `backend`, `infra`, final `harness`로 실행 책임을 나눕니다. `plan`과 모든 worker는 동일 event의 PR-head/push SHA·base/branch/created context와 기존 `prepare-current-plan.sh`를 사용하며 clean 실제 HEAD와 고정 SHA를 확인합니다. 선택 권위는 기존 current-diff/승인 target·focused/aggregate·legacy/full·Closure 계약 그대로입니다.

CodeBuild `plan`은 private `ci-plan.sh`로 다섯 literal true/false flag와 final plan digest만 출력합니다. 모든 worker는 private `ci-run-lane.sh`에서 계획을 새로 계산해 여섯 hint를 대조합니다. `harness_policy`는 flag와 무관하게 성공한 plan 뒤 항상 실행하며 semantic 문서·parity·선택된 policy 회귀만 소유합니다. 제품 앱 설치·검사와 실제 Infra smoke는 실행하지 않습니다. [ADR 0031](../decisions/0031-ci-application-validation-reuse.md)에 따라 네 앱은 plan/reuse에 의존하고 자기 exact proof가 없으면 선택된 검사를 실행합니다. Infra는 성공한 plan만 필요하며 재사용하지 않습니다. Policy 결과에 앱/Infra 실행을 종속시키지 않습니다. 누락·형식 오류·false flag·digest 불일치는 성공이 아니며 output을 명령·경로·ref로 실행하지 않습니다.

CI Frontend aggregate만 고정 leaf를 Shared 4개, Web 4개, Native 2개로 나누고 모두 `TURBO_FORCE=true`를 유지합니다. Shared focused의 export와 양쪽 forced consumer typecheck, Backend exact selectors, 기존 bounded Infra runner도 보존합니다. Lane 내부 순서는 그대로지만 lane 사이 전역 순서·첫 실패 전체 중단은 요구하지 않습니다. 임시 생성물이나 설치 결과를 job 사이에 넘기지 않습니다. Local public 네 명령·aliases와 Closure E의 literal aggregate 및 fail-fast 순서는 유지합니다. 기존 private `ci-bootstrap.sh`의 `java=true|false` interface도 남지만 workflow에서는 더 이상 호출하지 않습니다.

Final `harness`는 reuse를 포함한 모든 upstream job을 needs로 받아 failure/skip에도 집계합니다. Plan/policy success, unselected skipped, selected fallback success와 selected exact skipped를 구분하고 Infra selected success를 요구합니다. Exact는 develop first-attempt push의 성공한 reuse job에서 받은 유효한 네 output 중 해당 literal proof만 허용합니다. PR/main/manual의 expected reuse skip은 허용하지만 selected 앱 skip은 실패입니다. Missing/malformed·failure/cancel·unproven skip·unselected success는 실패이고 workflow 취소도 green으로 바꾸지 않습니다. Job의 `always()`는 유지하고 정상 step은 `success() && !cancelled()`로 실행하며 마지막 `cancelled()` step은 exit 1로 닫습니다. 집계와 마지막 취소 확인까지 인지된 취소를 처리하며 그 뒤 GitHub post-action·terminal 보고와 교차하는 취소의 원자적 처리는 보장하지 않습니다. Final은 검사 명령을 재실행하지 않습니다. `plan`·`reuse`·final은 10분이며 전체 아홉 job은 동일한 기존 AL2023 Medium CodeBuild labels와 각 timeout, 같은 run-number Harness slot(`0,3,6,9` 기본, `1,4,7` -2, `2,5,8` -3)을 `queue: max`·running 비취소로 공유하여 직렬 실행합니다. PR first-attempt supersession과 rerun/non-PR 분리, 다른 CI의 공용 slot은 바꾸지 않습니다.

[ADR 0034](../decisions/0034-ci-codebuild-only-runners.md)에 따라 현재 여섯 workflow의 18개 job 모두 기존 CodeBuild project/run/attempt label과 `instance-size:medium`을 사용합니다. Multi-job run의 label 집합은 동일하며 Auth/Terraform single-job만 `image:ubuntu-7.0`을 추가합니다. Harness 아홉 job은 기존 세 run-number group을 공유하고 다른 다섯 workflow의 모든 job은 공용 `pinpop-codebuild-medium`·`queue: max`를 사용합니다. Trigger·workflow supersession·read-only 권한·검사/receipt/reuse/GoCD authority는 유지하며 scheduling/capacity·queue 단축을 보장하지 않습니다. 사용자 재승인에 따라 이번 실제 복구 완료는 활성 Harness/Container/PostgreSQL이며 Auth/Terraform의 GitHub disabled_manually를 유지합니다. Auth browser/전체 CI와 disabled Terraform 전체 release/Migrator/MQ runtime·기존 package baseline 해결·재활성화는 후속 별도 Approved feature의 완료 책임입니다. Source routing·actual offline process 격리 검증을 두 workflow의 runtime 성공으로 확대하지 않습니다.

Terraform Check의 실제 dev2/prod5/GoCD1 root와 backend-schema probe는 pinned Terraform1.13.5·locked AWS6.47.0을 사용하는 credential/config/socket 없는 network-none child에서 실행합니다. 온라인 준비는 합성 provider-only config의 lockverified mirror만 만들고 실제 validation은 read-only mirror만 사용합니다. 기존 production Python fixture에 포함된 실제 Terraform mock/hostile 검사도 고정 `prod-fixtures` child task 안에서 실행합니다. 이 도구 이미지는 pinned Terraform·Python3.12·Node22.14 binaries만 조합하고 온라인 build context는 고정 Dockerfile 하나이며 app source는 포함하지 않습니다. 나머지 structural/mutation·release Docker smoke는 ambient AWS/TF credential/config를 제거한 host shell에서 실행합니다. `ci-runner-isolation`은 네 exact executable helper/test의 lightweight contract consumer이며 literal argv·600초/TERM30초·finalized closed ID·fixture input identity를 유지합니다. 실제 Docker/offline integration은 Approved Work와 Closure E의 별도 필수 검사이며 contract fixture 성공으로 대신하지 않습니다.


CI의 `pnpm_config_verify_deps_before_run: 'false'`로 암묵적 설치를 막고 각 worker의 기존 `install_once()`가 frozen install을 최대 한 번 수행합니다. Policy·Infra·plan/final과 Backend focused는 설치하지 않으며 JDK 21은 Backend만 준비합니다. Shared/Web/Native의 기존 pnpm cache 설정은 유지합니다. Backend는 focused 0-install 경로가 빈 store를 공용 immutable key에 저장하지 않도록 pnpm cache를 사용하지 않으며 aggregate의 기존 frozen install은 유지합니다. 기존 cache key/provider/TTL과 다른 worker의 저장 계약은 바꾸지 않습니다. 기본 job/step wall time은 active compute나 비용 절감의 증명이 아닙니다.

### Post-merge Validation Receipt

[ADR 0028](../decisions/0028-ci-post-merge-validation-reuse.md)의 Container Smoke·PostgreSQL Local shadow 계약은 유지합니다. PR first attempt의 heavy command 전에 `pinpop-ci-validation-receipt-v1`을 exact one-file, 16 KiB 이하, seven-day artifact로 업로드합니다. Receipt는 실제 checkout commit/tree/parents, base/head, workflow regular blob, versioned control과 bounded toolchain을 기록하지만 Pass를 주장하지 않습니다. Current-head run의 terminal `success`만 receipt에 검증 권위를 부여하고 rerun·unfinished·failed/cancelled/skipped run은 재사용하지 않습니다. 공용 schema/resolver/transport와 historical Harness receipt 지원은 변경하지 않습니다.

두 workflow의 ordinary single squash `develop` push decision job만 same-repository associated PR, first-attempt run, artifact와 Git commit/tree를 read-only API로 독립 확인합니다. Exact one PR/run/artifact, 24시간 window, actual squash tree, ordered synthetic parents와 workflow/control이 모두 같을 때만 literal `reuse_exact`입니다. Missing·expired·duplicate·malformed artifact, unsupported event/merge, pagination·API·timeout·Git/tool 오류와 unknown state는 fixed fallback reason으로 닫으며 untrusted 값을 shell/path/ref 입력으로 실행하지 않습니다. Shadow heavy job은 decision 결과와 무관하게 계속 실행하며 실제 생략은 활성화하지 않습니다.

승인된 [CI 분리 spec](../specs/features/ci-validation-lane-separation/spec.md)의 W2 cutover는 monolithic Harness receipt/decision을 퇴역시켰습니다. Old reuse Approved ref `59a09b1bb1e1e20934e73972cc1c879da5951e01`의 W1/repair 완료 기록·repair merge `094aa3fc42a3060c62bee0b08174c3946e4a7565`·실패 cohort는 보존합니다. 당시 activation은 R10 미충족으로 blocked였으며, [재승인된 split-app reuse](../specs/features/ci-post-merge-validation-reuse/spec.md)와 ADR 0031은 옛 Harness topology/cohort 의무만 전향 대체합니다. 과거 표본을 새 Pass로 바꾸지 않습니다.

새 `pinpop-ci-application-receipt-v1`은 네 앱의 PR attempt 1에서 fresh hint 대조 후 실행 전에 준비하며 optional upload 실패는 실제 검사를 막지 않습니다. `ci-reuse.sh`는 동일 preparation/identity/hint를 새로 확인하고 read-only API와 strict ZIP으로 lane마다 독립 판정합니다. 유일한 merged PR/current-head run·app job terminal success, 24시간/attempt bounds, artifact ownership/digest, 실제 PR-head와 squash의 앱 입력 equality, historical base ancestry, loaded workflow regular blob, unchanged control과 actual lane execution projection이 모두 같아야 exact입니다. [ADR 0033](../decisions/0033-ci-application-input-equivalence.md)에 따라 whole-tree fast path 뒤 tree가 다르면 bounded direct inventory의 path/mode/OID를 비교합니다. 기본은 모든 tracked 입력이며 승인된 닫힌 비입력만 제외하고 불완전·unknown·nonregular·mode 변경은 부분 비교로 통과시키지 않습니다. Schema는 유지하고 control v2에 helper/표를 결속하며 v1 receipt는 fallback입니다. 현재 PR API base나 synthetic workflow 전체 tree, PR 변경 목록·merge-base diff, cross-run policy digest를 대신 비교하지 않습니다. Same-run digest 검증은 유지합니다. Handled fallback·unexpected decision failure/missing output은 selected 앱 실행으로 돌아가되 final은 후자의 오류를 숨기지 않습니다. Plan failure/전체 취소는 실행 강제 예외입니다. Policy와 선택된 Infra는 항상 실제 실행합니다.

Strict decoder의 bounded canonical JSON 부분만 공용 export로 재사용하며 기존 v1 schema/resolver/default parser·HTTP repair 회귀는 유지합니다. 새 workflow는 split predecessor 또는 동일 reuse bytes에서 새 regular bytes로 향하는 frozen pair만 exact 등록합니다. Full-execution rollback은 네 앱 조건·final·exact selector/fixtures·현행 문서를 함께 전향 복구합니다. 실제 네 PR producer와 applicable v1 CI 성공은 Work, own merge fallback 및 후속 자연 exact/fallback·비용 관측은 Closure 책임이며 구현만으로 실제 절감을 주장하지 않습니다.

### Trusted Window And Frozen Dataset

Trusted endpoint `D`는 기본 `origin/develop` 또는 workflow가 주입한 event base commit입니다. Non-created `main|develop` push만 `D`가 HEAD ancestor인지 먼저 확인합니다. PR, created push와 local invocation에는 이 ancestor predicate를 적용하지 않습니다. Comparison base는 `V=merge-base(D, HEAD)`입니다.

Dispatcher는 시작 시 다음을 rename-off/NUL로 각각 정확히 한 번 열거합니다.

- `committed.nul`: `V..HEAD`
- `staged.nul`: `HEAD` 대비 index
- `unstaged.nul`: index 대비 worktree
- `untracked.nul`: nonignored untracked
- `paths.nul`: 위 네 파일의 sorted-unique union

Routing/surface/profile/scope/artifact/shell/JSON/parity/focused-policy/whitespace consumer는 frozen union 또는 source membership을 사용하고 Git path를 다시 열거하거나 newline 목록으로 변환하지 않습니다. Committed는 HEAD blob, staged는 index blob, unstaged/untracked는 worktree regular-file snapshot을 검사합니다. Backend paired helper가 eligible일 때만 dispatcher가 frozen changed path에서 유도한 exact same-package의 current test-named path/type/content를 bounded NUL auxiliary snapshot으로 한 번 고정합니다. 이 snapshot은 direct-test consumer 선택 전용이며 repository-wide, 다른 package, non-test 또는 transitive dependency authority가 아닙니다. Deleted path는 routing/scope에는 남고 content 검사가 필요한 곳에서만 skip합니다. Untracked binary와 symlink는 text hygiene에서 제외하고 special type은 application command 전에 실패합니다.

Secret scan은 frozen current source와 `V..HEAD` 각 commit의 changed blob을 검사하여 add-then-remove secret도 차단하지만 이 history는 mode/profile/scope/evidence 입력이 아닙니다. 별도의 bounded history 예외는 위 검증된 source-free Closure의 live Work별 `M^1..M` source enumeration뿐이며 네 current-diff dataset을 대체하지 않습니다.

HEAD, symbolic branch, resolved D, full index, tracked/index diff와 nonignored untracked path/type/content identity를 freeze 전후와 command 뒤 비교합니다. Drift가 있으면 남은 command를 중단하고 자동 restore하지 않습니다. Ignored install/build output은 identity 밖입니다.

### Policy Fixture Selection

[ADR 0022](../decisions/0022-harness-policy-fixture-selection.md)에 따라 policy fixture는 depth/breadth와 별도로 private `none|groups|full` 계획을 사용합니다. `select-policy-checks.mjs`의 닫힌 exact mapping이 공통 selector/runner/실행 경계는 full, 개별 group 파일은 자기 group, runtime control은 지정 consumer union, 알려진 문서·application은 none으로 선택합니다. Application root 안의 exact manifest·lockfile과 infra는 등록된 frozen content 기여를 합치며 nested manifest·새 topology는 등록 전 실패합니다. 미등록 control/path는 ADR 0027의 검사 등록 누락으로 실패하며 malformed NUL/UTF-8, unsorted/duplicate input과 authority/plan drift는 실패합니다. 새 dependency/control은 같은 승인 변경에서 mapping과 회귀를 정렬합니다.

자동 Work/spec/execution은 frozen current union, Closure의 E 준비는 검증된 live Work merge union을 사용합니다. 넓은 Path scope와 unrelated history로 선택하지 않습니다. Group은 기존 12개 순서로 정규화하며 선택된 group은 최대 한 번 실행합니다. Source-free Closure final은 historical policy fixture를 선택하지 않습니다. 현재 문서/candidate 검사는 계속 수행합니다.

직접 `harness:full`, 실행 권위가 있는 table의 명시적 `harness|repository`, no-marker Approved full-depth Work와 Closure E 준비는 full fixture를 유지합니다. 자동 repository aggregate나 inferred harness는 [앱/policy 분리 spec](../specs/features/harness-app-policy-separation/spec.md)에 따라 fixture none/subset일 수 있습니다. 별도 explicit policy/integration은 해당 검증 단계에서 수행하며 신규 계획에 자동 하한을 반복하는 target을 추가하지 않습니다.

Direct quick은 기존 trigger를 유지합니다. Exact `package.json` 또는 `scripts/harness/`, `docs/harness/`, `docs/specs/templates/` descendant가 current union에 있을 때만 같은 union을 mapping에 전달합니다. Trigger가 없으면 AGENTS/domain/unknown만 바뀌어도 fixture none이며 application은 항상 none입니다. Trigger와 unknown이 섞이면 등록 누락으로 실패합니다. Quick에는 승인 target·legacy override를 적용하지 않습니다.

Work gate와 Closure E preparation은 같은 policy selector와 provenance를 사용하며 none이면 policy command를 만들지 않습니다. Closure final은 historical policy를 선택하지 않습니다. New private policy fields/argv와 current/merged inputs는 기존 control hash/identity에 결속됩니다. `test-policy.sh`의 no-argument core, explicit full/groups는 유지하고 명시적 중복 group도 한 번으로 정규화합니다. Routing 검사는 실제 runner/selector와 temporary sentinel bodies로 순서·count·실패를 확인하며 real regression을 대신하지 않습니다. 전체 선택 집합을 유지하며 아래 등록 group만 로컬에서 재사용할 수 있습니다. Standalone runtime probe, CI·explicit 검사의 실제 실행과 외부 실행 승인 경계는 유지합니다.

### Policy Fixture Reuse

[ADR 0023](../decisions/0023-harness-validation-reuse.md)과 [fixture 정리 spec](../specs/features/harness-fixture-simplification/spec.md)에 따라 Work의 로컬 check/scoped와 Closure E 준비는 canonical policy group의 동일 입력 성공 결과를 재사용합니다. 별도 group 목록을 두지 않으며 artifact·execution·public-interface 회귀는 작은 합성 저장소와 이력을 사용합니다. Closure final은 fixture 재사용도 선택하지 않습니다.

Private `policy-reuse.mjs`는 공통 runtime tree, runner/helper와 group 본문, 소비하는 package/workflow·template·domain catalog·parity control의 원문 bytes/type·추가·삭제를 입력으로 등록합니다. 전체 Harness를 복사하는 spec-selection은 tests를 포함한 전체 tree를 사용합니다. 실행 환경과 도구의 경로/내용도 입력입니다. 호출 metadata인 `NODE`는 기존 routing/npm 환경 정리와 함께 제거하며 같은 정리된 환경으로 입력을 비교하고 fixture를 실행합니다. Synthetic repo의 Git config는 fixture 본문이 구성하고 외부 system/global Git config·template·attributes는 격리합니다. PATH는 실제 resolve된 도구로 비교합니다. HEAD·branch·Work evidence는 별도 합성 key가 아니며 Markdown 전체 제외나 lifecycle projection은 없습니다. 등록 범위에서 입력을 확인할 수 없으면 실제 실행합니다.

저장 위치는 realpath Git common directory의 `pinpop-policy-results/v1/`이며 같은 저장소의 worktree 사이에 공유합니다. 저장소 식별값·group·입력·실제 성공·command·완료 시간·소요 시간을 확인하고 누락·손상·다른 저장소 기록은 miss로 실행합니다. 신뢰 경계는 로컬 사용자와 그 사용자가 관리하는 Git directory이며 같은 OS 사용자의 의도적인 기록 위조는 보장 밖입니다. 외부 결과를 가져오는 public CLI/env나 서명 체계는 없습니다. Group 실행은 각각 별도 process/tempdir를 사용하고 성공 뒤 source/control/input identity를 다시 확인한 결과만 atomic하게 저장합니다. 실패·중단·drift 결과는 저장하지 않습니다.

Current diff·topology·secret·lifecycle·artifact·참조·parity와 source/control identity는 매 invocation에서 확인합니다. Root package의 canonical command와 HEAD/index/worktree 형태는 fresh parity에 포함합니다. 소비자 선택 fixture가 읽는 exact workspace/patch/workflow 원문도 group별 reuse 입력으로 등록합니다. CI는 로컬 cache를 읽거나 저장하지 않습니다. Direct quick/full/test-policy와 Work의 explicit/legacy/full/manual/integration은 실제 수행하며 Closure의 해당 의무는 E 검증 단계에서 수행합니다. 실행/재사용과 원래 command·결과·시간을 구분합니다.

### Validation Depth, Application Breadth And Profiles

Validation depth `quick|scoped|full`과 application breadth `none|focused|aggregate`는 frozen current diff에서 독립적으로 계산합니다.

- empty와 docs-only noncontract: `quick+none`
- canonical active spec/work/review/execution: `scoped+none`
- focused-eligible application source: `scoped+focused`
- harness/test, rule, ADR, template와 agent-only: `full+none`
- Backend aggregate-triggering source: current validation depth + Backend `aggregate`
- workspace와 infra: 등록된 내용·직접/간접 소비자의 profile과 policy를 독립 선택; 일반 미분류·미등록 설정은 비싼 검사·설치 전 실패
- direct scoped는 classified breadth를 유지하며 full-only path가 있으면 depth만 full로 승격합니다. Direct quick은 항상 breadth `none`, direct full은 repository aggregate입니다.
- 모든 mode는 selected pipeline 전에 common branch topology를 정확히 한 번 실행합니다.
- Lifecycle 확인 뒤 Work의 승인 targets와 actual 하한을 합칩니다. Closure final은 완료 문서 gate를 선택합니다. Common topology/content/secret 및 같은 policy command를 한 invocation에서 반복하지 않습니다.

Application profile은 다음 literal command를 사용하고 install과 command를 deduplicate합니다. Breadth `none`은 install/application command 0회입니다.

- `web-v1`: `web:lint`, `web:typecheck`, `web:build`, `map:web:test`
- `native-v1`: `native:typecheck`, `map:native:test`
- `backend-v2`: focused이면 pnpm install 없이 `./backend/gradlew -p backend test --tests <exact-FQCN> ... --console=plain` 한 번, aggregate이면 `pnpm run be:check` 한 번
- `shared-v1`: R7의 Shared asset/non-fixture JSON/나머지 src/non-src와 Design System 경로는 `TURBO_FORCE=true pnpm run frontend:verify`; Web/Native를 포함합니다.
- `shared-v2`: literal `pnpm --dir frontend/apps/web exec tsc --noEmit -p ../../packages/shared/tsconfig.json`, `pnpm run map:shared:test`, `node scripts/harness/select-shared-checks.mjs validate-exports`, `TURBO_FORCE=true pnpm run web:typecheck`, `TURBO_FORCE=true pnpm run native:typecheck` 순서입니다. Shared만 변경하면 Web lint/build/runtime test, Native runtime test와 Backend는 자동 추가하지 않습니다.

[ADR 0019](../decisions/0019-harness-shared-work-validation.md)의 ordered exact path 규칙을 적용합니다. 기존 infra/root/workspace/lock/nested manifest 우선순위 뒤 exact Shared src의 두 asset root를 먼저 frontend로 분류하고, 그 밖의 lowercase `.ts`와 exact `fixtures` directory segment 아래 `.json`만 focused로 분류합니다. 나머지 Shared package 경로는 frontend, 다른 unknown package는 검사 등록 전 실패합니다. 삭제와 rename-off old/new path도 같은 하한을 보존합니다.

Exact Shared manifest의 export-only 예외는 `V -> HEAD`, `HEAD -> index`, `index -> worktree`, `absent -> worktree`의 relevant representation에서 regular UTF-8 object, 동일한 non-export 값과 canonical regular export target을 확인합니다. 조회/content/secret 실패를 fallback으로 성공 처리하지 않습니다. Public export runner는 physical harness root의 모든 bare root/subpath를 default/types target과 대조하고 installed Vitest로 실제 import합니다. Probe/config는 ignored app `.turbo/` 아래에서 생성·정리합니다.

Backend focused는 filename/package가 일치하는 package-private single top-level test class와 eligible paired helper의 bounded same-package direct test consumer만 exact class selector로 실행합니다. Main/build/resource, 삭제·rename, nonregular, public/unmatched/helper-only/malformed seed와 ambiguous snapshot은 aggregate입니다. Non-test, cross-package와 indirect/transitive consumer completeness는 Closure E 준비의 관련 Backend package baseline이 소유합니다. No-marker Approved의 기존 actual full 의무는 유지합니다.

Backend aggregate는 함께 선택된 Web/Native/Shared 검사를 보존합니다. 한 invocation에서 고정 check identity·argv·cwd와 필수 env가 같은 검사만 합치고 Shared의 강제 실행 조건을 유지합니다. Frontend aggregate의 고정 wrapper와 Shared typecheck script가 실제 포함 계약과 같을 때만 Shared baseline을 subsume하며, 미포함 public export 검사는 남깁니다. Split 실행은 Shared, Web, Native, Backend 순서이고 opaque frontend aggregate는 자체 순서를 유지하며 Backend 전에 실행됩니다. Direct full은 frozen install 최대 한 번 뒤 `TURBO_FORCE=true pnpm run frontend:verify`와 `pnpm run be:check`를 각각 한 번 실행합니다. Quick secret scan과 topology는 반복하지 않습니다.

[ADR 0026](../decisions/0026-validation-test-fixture-pruning.md)에 따라 일반 Backend `test/check`는 deterministic receipt validator와 mutation rejection을 유지하지만 actual wall-clock composition smoke를 실행하지 않습니다. Backend Work·Closure, direct full과 repository fallback도 standalone full timing을 자동 추가하지 않습니다.

기존 `./backend/gradlew -p backend placeResolutionProviderScopedConcurrencyTimingReceipt --console=plain`, timing CLI, schema/resources와 PP-154 study engine은 explicit opt-in 권위로 유지합니다. Approved spec/work/execution이 literal timing 또는 benchmark command를 요구하면 해당 단계에서 별도로 실행하고 결과를 그 artifact에 기록합니다. Backend target, path, broad scope나 unrelated history만으로 측정을 추론하지 않으며 synthetic validator 결과를 실제 timing 또는 성능 evidence로 사용하지 않습니다.

`bash scripts/harness/tests/shared-runtime-probe.sh`는 exact committed HEAD의 temporary clone에서 실제 frozen install·Shared suite/tsc·bare export와 warm-cache 뒤 Shared-only 타입 오류의 양쪽 forced consumer failure를 확인합니다. 자동 core/full/focused policy group에는 등록하지 않으며 policy application-none 비용과 별도 기록합니다. Spec의 별도 probe/manual 검증 의무는 target baseline과 함께 보존합니다.

### Registered Consumers And Missing Mappings

[ADR 0027](../decisions/0027-harness-bounded-infra-selection.md)에 따라 Harness 자체 회귀, 제품 검사와 infra 검증을 독립 선택합니다. 순수 Harness의 호출부·실행기 변경은 필요한 policy만 실행하고 Backend·Frontend·DB를 자동 추가하지 않습니다. 공통 실행/선택 경계는 full-policy입니다.

- 세 exact workflow의 top/job concurrency-only는 모든 관련 regular frozen representation의 동일 mode와 나머지 원문 동일성을 증명합니다. Harness workflow는 dispatcher policy, 다른 둘은 policy/application none입니다. 그 밖의 workflow 변경은 exact 등록 없이는 실패합니다. CI lane cutover는 actual predecessor를 before-only, cutover bytes를 after로 regular 100644에 directional 등록하고 모든 frozen pair를 검사합니다. Unknown bytes·삭제·nonregular·mode 변경·중간 변경/복원은 endpoint 동일성이나 generic 허용으로 우회하지 않습니다.
- Verified Closure의 Harness workflow만 historical `M^1→M` 판정과 `M→E` 연결을 구분합니다. 각 historical pair는 기존 등록으로 검사하고, 정확한 app-reuse E에 대한 연결은 위 복구 Spec의 monolithic/split/app 세 regular `100644` 표현만 허용하여 소비자를 합칩니다. 새 허용은 monolithic→app의 Closure 연결 하나이며 Work/current-diff의 직접 전환·역방향 허용은 아닙니다. 기존 homogeneous/scheduling·다른 workflow의 판정과 frozen refs/원문 identity는 유지합니다.
- `select-infra-checks.mjs`의 닫힌 SQL/provisioner 표는 Backend 소비자와 필요한 smoke만 합칩니다. Runtime·edge 변경은 등록된 기존 static/runtime-tools/static-edge 검사, runtime README는 source-integrity를 선택합니다. `run-infra-check.mjs`는 등록된 literal argv만 실행하며 600초 제한과 TERM 뒤 30초 process-group KILL을 유지합니다. Timeout/cancel은 실패이며 Docker daemon resource 정리 완료를 보장하지 않습니다.
- GoCD W1은 activation schema·policy·policy test의 세 exact regular 100644 파일을 `gocd-policy`에 연결합니다. Finalized plan allowlist에는 gocd-policy/control/intake/package/dev/ops 여섯 private ID를 선언하되 실제 command/consumer는 해당 source를 추가하는 Work에서만 등록합니다. W1에는 policy test만 있으며 미래 파일의 부재를 Pass로 취급하거나 `infra/gocd/` prefix를 허용하지 않습니다. Secret/current-source/control identity와 실제 fixture가 읽는 exact reuse 입력을 함께 유지합니다. 이는 ADR 0027의 닫힌 command inventory에 대한 추가이며 새 public target은 아닙니다.
- 승인된 `deploy-aws-dev-service-activation`에 따라 이번 신규 파일의 exact addition만 허용하며 최종 regular 존재를 요구합니다. 같은 selector의 `SEPARATE_TERRAFORM_PATHS`는 기존 Terraform CI와 Work candidate·Closure E의 필수 로컬 검사 소유로 명시 등록합니다. Harness는 이 목록의 Terraform 검사를 자동 실행하거나 성공으로 판정하지 않습니다. 독립 verifier/reviewer는 기존 Work/closure evidence의 실제 명령·source ref·결과를 확인하며 누락 시 전체 Pass를 기록하지 않습니다. Workflow·toolchain·새 receipt는 추가하지 않고 그 밖의 unknown/nonregular/삭제 실패 정책은 유지합니다.
- 승인된 `deploy-aws-production-runtime` W1은 D5의 production Terraform 41개·helper/config/release 40개 exact 경로만 같은 별도 검사 책임으로 등록합니다. 후속 Work의 파일 부재를 현재 검사 성공으로 취급하지 않고 각 owner의 literal credential-free 검사를 Work/Closure E에서 실제 수행합니다. Terraform workflow는 W1의 frozen 기존 bytes와 W7이 이후 등록할 actual bytes만 허용하며 concurrency-only 예외를 추가하지 않습니다. 실제 CI 연결은 파일을 완성한 W7의 책임이고 새 runner/check ID·generic production prefix는 없습니다.
- `select-workspace-checks.mjs`는 exact manifest의 등록 field/command signature·공유 compiler 소비자, Turbo/workspace 설정, 두 document lock과 고정 MapLibre patch 참조를 비교합니다. Web/Native 앱 내부 변경은 해당 앱, Web-hosted TypeScript와 공통 Frontend 설치 graph는 Frontend를 선택합니다. MapLibre patch-only는 Native, lock application document와 mixed이면 Frontend union으로 중복 제거합니다. pnpm toolchain document는 full-policy+Frontend이며 Backend를 자동 추가하지 않습니다.
- 일반 미분류·미등록 infra/policy 입력·지원 밖 workspace 의미는 Work/preflight/Closure E 및 explicit full에서도 exact path·representation·field·이유를 알리고 exit 1로 실패합니다. 같은 승인 변경에서 실제 소비자·고정 검사와 회귀를 등록해야 하며 arbitrary command/경로 탐색이나 자동 full/none으로 대체하지 않습니다. Direct quick의 무trigger/application-none 경계와 source-free 완료 문서 gate는 유지합니다.
- 전체 policy와 application은 실제 소비자 union, 공통 Harness 실행 경계, approved target, legacy obligation 또는 manual full 근거를 구분합니다. 새 planning 추가 target은 기본 `none`입니다. 추가 전체 검사에는 소비자·자동 선택으로 부족한 이유·실행 단계를 적습니다. 기존 활성 전체 의무는 해당 feature의 적법한 개별 material reapproval 전까지 유지하고 completed evidence는 수정하지 않습니다.

### Document Impact And Closure Evidence

Private `document-impact.mjs`는 base/HEAD/index/worktree의 경로·mode·sibling·source representation과 변경된 완료 artifact 불변성을 공유 inventory로 확인합니다. Source-only Work 탐색은 Approved/Planned와 Path scope metadata를 사용합니다. 이 구조 조회를 전체 semantic 검증으로 기록하지 않습니다.

일반 문서 검증은 해당 feature의 Work graph와 typed reference를 상세 검사합니다. Execution의 Feature slug/Spec ref와 역방향 소비자도 포함합니다. 공통 입력·참조 불확실성·explicit/legacy full은 전체 corpus를 유지합니다. Closure final은 현재 완료 feature를 검사하고 역사적 domain/ADR 참조는 E에서 읽습니다. B가 추가한 execution이나 다른 feature 문서 전체를 E..D로 열거·검증하지 않습니다. E/V/D와 완료 책임은 위 Closure 절을 따릅니다.

### Corpus And Legacy Compatibility

Unchanged base-`Reviewed` feature tree와 terminal execution record는 content/mode immutability만 확인한 뒤 semantic schema parsing을 생략합니다. 그 tree의 spec/review/work를 add/edit/delete/rename하면 successor 존재와 관계없이 실패합니다. Existing Owner override terminal body를 Pass나 새 enum으로 재해석하지 않습니다.

Legacy compatibility: base-relative byte-identical inert metadata

Exact comparison base의 같은 active artifact에 이미 있는 다음 record만 ordered raw bytes를 그대로 운반할 수 있습니다.

- Verification Plan의 `- Freshness mode:`와 `- Branch impact mode:` line
- `## Scope Amendments`
- `## Branch Impact Projections`
- `## Verification Digest`
- `## Projected Evidence`

이 record는 scope, freshness, profile 또는 evidence authority가 아닙니다. Add/edit/delete/reorder 또는 새 path 선언은 실패합니다. 새 template/spec/work는 이를 처방하지 않습니다. Active legacy record가 0이 된 뒤 별도 successor contract가 comparator를 제거할 수 있습니다.

### Compatibility Aliases

Pre-v2 active artifact가 아직 참조하므로 `harness:validate`, `harness:agents`, `harness:secrets`, `harness:test`는 별도 routing/policy가 없는 direct forwarding alias로만 남습니다. 신규 문서와 template은 canonical four command만 사용합니다. Active/nonterminal alias consumer와 Prepared/Approved execution consumer가 모두 0이면 successor contract가 alias를 제거할 수 있습니다. `harness:test:full`은 제거됐습니다.

## Branch Topology

- Base에 SDD와 pre-PR entrypoint가 모두 없을 때만 initial bootstrap입니다. Bootstrap PR은 `main`을 대상으로 하고 exact merge SHA에서 `develop`을 생성합니다.
- Established spec/work/closure/execution PR은 `develop`을 대상으로 합니다. `main`은 release safety branch입니다.
- Created `develop` push의 HEAD는 exact `refs/remotes/origin/main`이어야 합니다.
- 이 계약은 release promotion 예외를 추가하지 않습니다.

## AI Extraction Assets

현재 harness에는 `ai-harness/`를 두지 않습니다. 실제 prompt/model 실행, structured schema와 golden fixture가 필요한 Approved spec에서 별도 contract로 추가합니다.
