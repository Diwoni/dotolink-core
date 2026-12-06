# Work Item: Freshness 계약 기록과 소비자 enforcement

Status: Merged
Feature slug: `harness-evidence-freshness`
Work ID: `freshness-contract-records`
Approved spec ref: 5e2c525a181ea27537a3e60b25cf4621bfcb7e01
Surfaces: repository
Path scope: .agents/skills/implement-from-spec/SKILL.md, .agents/skills/verify-from-spec/SKILL.md, .claude/skills/implement-from-spec/SKILL.md, .claude/skills/verify-from-spec/SKILL.md, docs/architecture/current-state.md, docs/decisions/0004-canonical-key-projection-freshness.md, docs/harness/roles/verifier.md, docs/harness/sdd.md, docs/specs/README.md, scripts/harness/check-agent-parity.sh, scripts/harness/tests/agent-parity.sh, scripts/harness/tests/multi-pr-lifecycle.sh, scripts/harness/tests/run.sh
Acceptance criteria: AC12
Depends on: content-addressed-freshness-gate
Owner: u-s-jun
Merged ref: 93f58af0ec29884ae9bafb29b7fccd46f397cfab
Verification base ref: b5764daa859a5350c415c20b8a907217a4b2ca82
Verification result: Pass
Verified by: codex.pinpop-verifier
Verified at: 2026-07-30T21:05:48Z
Review result: Pass
Reviewed by: codex.pinpop-reviewer
Reviewed at: 2026-07-30T21:15:16Z

## Scope

- `docs/harness/roles/verifier.md`에 active 2-mode freshness, lower-bound `Verification base ref`, candidate 산출 절차와 digest-mode 의무를 반영합니다. Verifier는 changed-path gate가 실행하지 않은 surface와 projection 밖 입력(vitest 설정, nested manifest, Gradle 설정, 수동 검증 입력)의 변화 여부를 판정해 필요하면 재검증을 요구합니다. `(V, BASE]` collision은 gate가 기계 검출하므로 별도 수동 attribution은 요구하지 않습니다.
- Codex와 Claude의 `implement-from-spec`, `verify-from-spec` skill 쌍 4파일에 같은 계약을 반영하며 각 쌍은 parity checker의 byte 동일성 검사를 통과하도록 동일하게 편집합니다.
- `scripts/harness/check-agent-parity.sh`에 exact active SDD marker와 freshness anchor 상수 및 `require_reference` 호출을 추가해 필수 pre-PR gate(`harness:agents`)에서 marker-only, consumer-only와 이후 contract drift를 거부합니다. 기존 anchor 관용구를 재사용합니다.
- `docs/harness/sdd.md`의 marker를 `disabled-v1`에서 `canonical-key-projection-v1`로 바꾸고 `docs/specs/README.md`를 active adoption 상태로 갱신합니다. Marker가 처음 active인 first-parent commit에 role·skill·parity readiness bundle 전체를 같이 넣으며 서로 다른 commit의 partial activation을 허용하지 않습니다.
- `scripts/harness/tests/agent-parity.sh` fixture에 `docs/harness/sdd.md`를 추가하고 counted 케이스 5건을 추가합니다. 비카운트 helper인 `expect_parity_subcase_fail_contains`는 사용하지 않습니다. `scripts/harness/tests/multi-pr-lifecycle.sh`에는 readiness 없는 active transition 거부와 same-commit complete transition 통과 2건을 추가합니다.
- `docs/architecture/current-state.md`를 canonical projection freshness active 최종 상태와 item 3 merge 뒤 실제 test count로 갱신합니다.
- `docs/decisions/0004-canonical-key-projection-freshness.md`를 0002·0003 형식(단일 `## Status`가 `Accepted`)으로 추가하고, versioned atomic activation, lower-bound V, changed-surface/projection/manual 3층 보장, post-verification overlap의 보수적 stale 처리, candidate renderer 경계와 실채택 뒤 rollback이 영향 artifact 처리를 동반한다는 점을 Consequences에 기록합니다.
- Item 2가 설치한 lifecycle 판정 로직은 수정하지 않고 marker와 consumer bundle만 전환합니다.
- 이 item의 `## Verification Plan`은 freshness opt-in 라인을 선언하지 않습니다.

## Merge Safety

- Original source work의 merge safety와 atomic activation은 prior completed W3 `c310aba094db70825af822d94a18870b580cf2bf`의 source, contract, test와 current-state history로 입증합니다.
- 새 evidence-only work PR은 이 work item lifecycle artifact 하나만 변경하고 source, harness, spec, review, sibling work item, `docs/architecture/current-state.md`, application과 외부 상태를 변경하지 않습니다. 선행 item(`content-addressed-freshness-gate`)의 새 evidence-only merge를 전제합니다.
- Merge 전에는 artifact branch/PR을 폐기할 수 있습니다. Merge 뒤 evidence 결함은 새 artifact-only material reapproval로 정정합니다. 이 work PR을 standalone revert하면 lifecycle artifact만 `Planned` snapshot으로 돌아가 transition을 깨뜨릴 수 있고 active marker나 consumer source는 disabled로 복구되지 않으므로 rollback 수단으로 사용하지 않습니다.
- Marker 또는 consumer source 동작을 바꿔야 하면 별도 승인된 source work와 forward fix가 필요합니다.

## Verification Plan

- 신규 counted 케이스 2건(multi-pr-lifecycle): readiness bundle 없이 marker만 active인 transition 거부, marker와 complete readiness bundle이 같은 first-parent commit인 transition 통과. 신규 counted 케이스 5건(agent-parity): active 동기화 상태 통과, verifier role anchor 제거 거부, `verify-from-spec` 양쪽 skill 동시 제거 거부, `implement-from-spec` 양쪽 skill 동시 제거 거부, SDD active marker/anchor 제거 거부. 양쪽 skill 동시 제거 형태는 기존 byte-parity가 아니라 신규 freshness assertion의 발화를 증명합니다.
- Historical introduction의 +2/+5는 prior completed W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`의 multi-pr 207·agent-parity 25와 prior completed W3 `c310aba094db70825af822d94a18870b580cf2bf`의 209·30 및 당시 committed evidence로 확인합니다. Original Approved ref부터 W3까지의 cumulative multi-pr +77, agent-parity +5, extended +82도 historical history로 확인합니다. 같은 W3 ref의 `docs/architecture/current-state.md`가 marker `canonical-key-projection-v1`, extended 391, multi-pr 209, agent-parity 30의 final active 상태를 기록하는지도 확인합니다. 새 evidence-only revalidation에서는 `BASE_REF`와 HEAD의 `scripts/harness/tests/run.sh` 및 `docs/architecture/current-state.md` blob·선언 count와 non-artifact source가 같고 current-state의 final active 상태가 정확하며, `bash scripts/harness/tests/run.sh multi-pr-lifecycle`, `bash scripts/harness/tests/run.sh agent-parity`, `pnpm run harness:agents`, `pnpm run harness:test:full`, `pnpm run harness:test`, `pnpm run harness:check`와 work PR CI의 fresh actual이 HEAD 선언값과 일치해야 합니다. +2/+5를 새 PR base에 다시 더하지 않습니다.
- Codex와 Claude skill 쌍의 byte 동일성을 확인하고, ADR 0004는 단일 `## Status` heading과 `Accepted` 값, code fence 밖 raw HTML 부재를 전용 명령으로 확인하며, historical W3와 새 BASE/HEAD의 current-state final active 상태 및 blob no-drift를 세 계약의 최종 상태 서술과 대조하는 수동 review evidence로 기록합니다.
- 문서에 "재검증 불필요", 전체 surface fresh, 수용 집합 단조 확장 또는 R7 closure 등가·오탐 0 주장이 없는지 확인합니다.
- Work PR diff의 PP-39 4축 audit를 수행합니다.

## Verification Results

Result: Pass

- Command: Node 22.13.0 / pnpm 11.10.0 `bash scripts/harness/tests/run.sh multi-pr-lifecycle` and `bash scripts/harness/tests/run.sh agent-parity`
  - Result: Pass — focused multi-PR lifecycle 209/209와 agent parity 30/30 cases가 통과했습니다. Readiness 없는 active transition 거부, same-commit complete activation 통과, active marker와 verifier/skill/parity anchor drift 거부가 포함됩니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:test:full` and `pnpm run harness:test`
  - Result: Pass — 현재 HEAD 선언값과 같은 391/391 extended cases와 8/8 core lifecycle cases가 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:agents` and `pnpm run harness:validate`
  - Result: Pass — 3 shared roles, 5 shared skills와 11 specs, 30 work items, 0 execution records가 통과했습니다.
- Command: Historical introduction, trusted first-active readiness와 current no-drift audit
  - Result: Pass — original Approved ref의 multi-pr/agent-parity/extended 132/25/309가 prior W1 173/25/350, prior W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`의 207/25/384, prior W3 `c310aba094db70825af822d94a18870b580cf2bf`의 209/30/391로 증가해 W3 own +2/+5와 cumulative +77/+5/+82를 입증합니다. Trusted first-parent first-active commit은 `c310aba094db70825af822d94a18870b580cf2bf`이고 parent는 `disabled-v1`, 해당 commit은 active marker, lifecycle gate, verifier role, Codex/Claude implement·verify skill 4파일과 parity enforcement readiness bundle을 함께 포함합니다. Exact base/HEAD `run.sh`, current-state와 non-artifact source는 같고, historical W3/current-state blob은 marker `canonical-key-projection-v1`, extended 391, multi-pr 209, agent-parity 30의 final active 상태를 정확히 기록합니다.
- Command: Skill parity, ADR 0004, contract wording와 PP-39 audit
  - Result: Pass — Codex/Claude implement 및 verify skill 쌍이 각각 byte-identical이고 ADR 0004는 단일 `## Status`와 단일 `Accepted` 값, raw HTML 0건입니다. Repository-wide overclaim 감사에서 재검증 불필요·전체 surface fresh·단조 확장·closure 등가·오탐 0 주장이 없으며 두 `is_first_parent_commit`은 full-consume `git rev-list --first-parent | grep -Fx` 표준형으로 `-q`가 없습니다. Candidate는 exact base와 동일해 projection 밖 repository input이나 application surface delta가 없고 외부 상태 command를 실행하지 않았습니다.
- Command: Independent verification by `codex.pinpop-verifier`
  - Result: Pass — prefix-free legacy exact base `b5764daa859a5350c415c20b8a907217a4b2ca82`, Approved/Planned snapshot, Implemented W2 dependency, prior W3 first-parent lineage와 AC12를 독립 확인하고 focused 209/209, parity 30/30, core 8/8, validation 11/30/0와 agent anchors 3/5를 재실행했으며 P0-P3 finding이 없습니다.

## Review Results

Result: Pass

- Finding: None — no P0-P3 finding.
- Reviewed snapshot: `e83a27fd0e59404fd95109640d47280ca65a2550`; exact Approved spec `5e2c525a181ea27537a3e60b25cf4621bfcb7e01`; exact PR/legacy verification base `b5764daa859a5350c415c20b8a907217a4b2ca82`.
- Scope and lineage: Pass — base부터 W3 lifecycle evidence 파일 하나만 변경됐고 reviewed snapshot은 base의 merge 없는 direct child입니다. Prior completed W3 `c310aba094db70825af822d94a18870b580cf2bf`, W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`와 original Approved lineage는 trusted first-parent history에 있으며, dependency W2는 exact base에서 `Implemented`입니다.
- Contract and state: Pass — W3는 freshness opt-in과 digest section이 없는 prefix-free legacy item이며 `Verification base ref`가 exact PR base와 같습니다. Approved spec, sibling work items, source, harness, application, `docs/architecture/current-state.md`와 `scripts/harness/tests/run.sh`는 base/HEAD에서 unchanged이고 top-level spec은 `Approved`를 유지하며 `review.md`는 없습니다.
- Acceptance criteria: Pass — trusted first-parent first-active commit은 `c310aba094db70825af822d94a18870b580cf2bf`이며 parent는 `disabled-v1`입니다. 해당 transition tree에는 active marker, lifecycle digest gate, verifier role, Codex/Claude implement·verify skill 4파일의 consumer/base anchors와 parity enforcement가 함께 있고 skill 쌍은 byte-identical입니다. Historical 132/25/309 → 173/25/350 → 207/25/384 → 209/30/391은 W3 own +2/+5와 cumulative +77/+5/+82를 입증하며, W3·Approved ref·base·reviewed snapshot의 run/current-state blob은 byte-identical한 final active 상태입니다. ADR 0004는 단일 `Status: Accepted`이고 raw HTML은 없습니다.
- Verification: Pass — main의 focused multi-PR 209/209, agent parity 30/30, full 391/391, core 8/8, agent anchors 3 roles/5 skills와 pre-transition validation 11 specs/30 work items/0 executions 근거를 검토했습니다. Verifier `codex.pinpop-verifier`는 focused 209/30, core 8, anchors 3/5, static 11/30/0과 AC12를 독립 재실행해 P0-P3가 없었습니다. Reviewer는 fixed Git snapshot의 scope/lineage/blob/count/readiness/ADR/PP-39/wording audit, `git diff --check`와 relevant shell syntax를 독립 확인했습니다. Reviewer-local package entrypoint는 현재 셸의 project-incompatible pnpm/Node 환경 때문에 증거로 세지 않았으며, exact-toolchain main/verifier 결과가 필요한 동적 coverage를 제공합니다.
- Merge safety: Pass — merge 전에는 artifact branch를 폐기할 수 있고, merge 후 evidence 결함은 새 artifact-only material reapproval로 정정해야 합니다. Standalone W3 revert는 active source를 복구하지 않으므로 rollback 수단이 아니며 source 동작 변경은 별도 승인된 source work와 forward fix가 필요합니다.
- External state: None — API, data, privacy, migration, credential, network, deploy, paid-provider 또는 기타 외부 상태 command가 도입되거나 실행되지 않았습니다.
- Independence: Pass — reviewer `codex.pinpop-reviewer`는 normalized comparison에서도 approver `u-s-jun`과 다릅니다.
- Residual risk: No new source or runtime risk. 이 review evidence commit 뒤 exact required toolchain으로 `pnpm run harness:validate`, final `pnpm run harness:check`와 CI를 실행해야 합니다.
- Lifecycle: Work review only — `review.md`, closure 또는 top-level `Reviewed` 전환을 승인하지 않습니다.
