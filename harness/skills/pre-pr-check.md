---
name: pre-pr-check
description: PinPop PR 전에 lifecycle parity secret과 실제 변경 surface를 검증한다
---

# Pre PR Check

Small을 포함한 모든 PR의 phase-aware 최종 gate입니다. SDD의 small은 실제 diff와 화면/동작 확인을, spec-gated 변경은 승인된 `Verification Plan`도 함께 검증합니다.

initial spec PR의 모든 work item은 `Planned`입니다. material reapproval spec PR의 work item은 `Planned` 또는 `Superseded`이며, closure와 execution snapshot은 live `Merged`와 frozen `Superseded`로 구성됩니다.

Validation authority: current-diff-v2

Legacy compatibility: base-relative byte-identical inert metadata

Validation contract: spec-impact-v1

Gate의 current dataset, phase 선택과 final 실행 책임은 [SDD](../../../docs/harness/sdd.md#closure)를 따릅니다.

1. 최종 candidate에서 `pnpm run harness:check`를 fresh 실행합니다. Work는 승인 검사와 actual 하한을 수행하고 Closure는 완료 문서 gate를 실행합니다. 직접 `harness:full`은 repository aggregate를 유지합니다.
2. skip된 필수 검사가 없는지 확인합니다.
3. Diff에서 판정된 phase가 의도와 맞는지 확인합니다.
   - `small`: Main의 의미 분류, artifact 없는 허용 범위와 실제 앱 검사·화면/동작 확인 결과; 별도 spec/work나 역할 Pass는 요구하지 않음
   - `spec`: initial이면 Approved spec과 all-Planned item, material reapproval이면 eligible Planned/Superseded item만 변경
   - `work`: spec/review 무변경, 정확히 한 Planned candidate 또는 initial Implemented evidence transition과 declared source 변경
   - `closure`: source 무변경, live Merged와 frozen Superseded item 및 Reviewed spec/review
   - `execution`: canonical execution record와 live-Merged/frozen-Superseded referenced snapshot
4. 실패를 실제 변경에 연결합니다. Source-only frontend의 small Pass는 승인 Work 전체 검증을 뜻하지 않으며, Work evidence 전 승인된 추가 targets와 AC는 SDD에 따라 실제 확인합니다.
5. Work PR이면 exact Approved ref, comparison base `V`, path scope, dependency, committed initial verifier와 필요한 reviewer transition을 확인합니다.
6. Closure이면 SDD의 E/V/D, source-free, 승인 contract와 Work 계보·scope·dependency·frozen artifact 및 E의 독립 역할 기록을 확인합니다. 검사 실행의 완전성은 E의 역할 검증 책임입니다.
7. Execution-record-only PR이면 record transition과 merged approval snapshot을 확인하고 실행 명령과 결과를 terminal record 및 PR에 기록합니다. Referenced spec과 기존 `review.md`는 수정하지 않습니다.
8. Execution record와 다른 변경이 섞였으면 일반 phase gate가 적용됐는지 확인합니다.

스크립트가 통과하지 않으면 commit/push/PR 완료로 보고하지 않습니다.

검사 재사용과 실제 실행 경계는 [SDD Policy Fixture Reuse](../../../docs/harness/sdd.md#policy-fixture-reuse)를 따릅니다.

## Activated Dev CD

별도 activation 이후의 dev routine CD만 [SDD Dev Routine CD](../../../docs/harness/sdd.md#dev-routine-cd)의 좁은 successor를 따릅니다. Source Work/closure와 bootstrap·activation·controller/role/target/정책 변경은 기존 Terminal 절차를 유지하며, 이 adapter나 Work Pass는 배포를 활성화하지 않습니다.

## Paid Work Pilot

`Paid work pilot`은 governance의 Reviewed 병합, consuming Approved spec의 `Paid pilot work items` opt-in과 정확히 한 Planned Work, merged Approved pilot record 및 별도 human 승인이 있을 때만 허용합니다. `docs/executions/README.md`의 candidate gate·공통 장부·supervisor를 사용하며 기존 Terminal과 MapTiler Work-session 계약은 별도로 유지합니다.

Execution phase는 Terminal의 Reviewed/Merged snapshot 또는 pilot의 Approved/Planned B/C snapshot을 해당 validator로 확인합니다. Source와 execution record를 같은 PR에 섞지 않습니다.
