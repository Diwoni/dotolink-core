# Work Item: Content-addressed freshness gate 전환

Status: Merged
Feature slug: `harness-evidence-freshness`
Work ID: `content-addressed-freshness-gate`
Approved spec ref: 5e2c525a181ea27537a3e60b25cf4621bfcb7e01
Surfaces: repository
Path scope: docs/architecture/current-state.md, docs/harness/sdd.md, docs/specs/README.md, scripts/harness/tests/multi-pr-lifecycle.sh, scripts/harness/tests/run.sh, scripts/harness/validate-pr-lifecycle.sh, scripts/harness/verification-digest-policy.sh
Acceptance criteria: AC7, AC8, AC9, AC10, AC11
Depends on: verification-digest-contract
Owner: u-s-jun
Merged ref: b5764daa859a5350c415c20b8a907217a4b2ca82
Verification base ref: 7ca2925beb1608274469665f84a09de4887667d4
Verification result: Pass
Verified by: codex.pinpop-verifier
Verified at: 2026-07-30T20:01:28Z
Review result: Pass
Reviewed by: codex.pinpop-reviewer
Reviewed at: 2026-07-30T20:12:19Z

## Scope

- `scripts/harness/verification-digest-policy.sh`에 ref별 activation/readiness anchor 판정 helper를 추가합니다. Readiness bundle은 active SDD marker, `validate-pr-lifecycle.sh` digest-gate anchor, verifier role, Codex/Claude implement/verify skill 4파일의 freshness anchor와 `check-agent-parity.sh` enforcement입니다.
- `scripts/harness/validate-pr-lifecycle.sh`: policy library source, `work_completion_evidence`와 `work_verification_evidence` 양쪽 digest tuple을 추가합니다. Prefix-free legacy mode는 exact-base 로직과 진단을 그대로 유지합니다. Digest 진입 P0은 Approved opt-in과 Approved ref/V 양쪽 readiness를 확인하고 disabled/invalid marker의 direct phase 호출을 거부합니다. Lower bound는 `Approved ref <= V <= BASE_REF <= evidence_ref <= HEAD_REF`, V의 exact Approved spec blob/status, exact Approved Planned work blob/status와 direct dependency `Implemented`를 요구합니다. `BASE_REF` first-parent ancestry에 더해 `BASE_REF..HEAD_REF` first-parent 구간 merge commit 0개를 temp materialization으로 강제하고 E2/E3 entry와 E4 key 열을 검사합니다.
- 신규 `validate_post_verification_scope_collision`은 `(Verification base ref, BASE_REF]` first-parent commit을 순회하고 각 parent/commit delta를 `git -c core.quotepath=false diff --no-renames --name-only`로 materialize해 rename-out의 원본과 대상 path를 모두 검사합니다. Lifecycle artifact만 path 단위 제외하고 effective scope(`Path scope` ∪ amendment path) overlap은 sibling 여부와 무관하게 거부하며, same-feature work transition 전체 skip은 두지 않습니다.
- Closure live item loop에 own-scope entry 재확인과 collision replay를 추가합니다. R3 규칙 1과 2 key의 `digest_entry(merged_ref, key)` 일치를 확인하고 dependency/toolchain entry는 제외하되, 각 item의 `(Verification base ref, merged_ref^1]` history에는 같은 `--no-renames` collision 검사를 적용해 referenced sibling merge도 검사합니다.
- Mode 분기와 무관한 work-phase precheck가 `BASE_REF..HEAD_REF` history에서 marker가 처음 active가 된 commit을 찾고 그 commit 자체에 readiness bundle 전체가 있어야 하며, gate·consumer·marker가 서로 다른 commit에 도입된 partial activation을 거부합니다.
- base-ancestor 요구, Approved ref ancestry, post-evidence diff, `Merged ref` first-parent, unreferenced-commit gate는 무변경입니다.
- `docs/harness/sdd.md`와 `docs/specs/README.md`에 lower-bound `Verification base ref`, historical readiness, 2-mode, disabled dormant gate, merge-free rebase workflow, `(V, BASE]` collision과 보수적 재검증, closure history/own-scope 재확인, changed-surface 밖 verifier 의무를 명문화합니다.
- `docs/architecture/current-state.md`를 dormant gate 설치·activation disabled와 item 2 merge 뒤 실제 누적 test count로 갱신합니다.
- Digest positive/negative lifecycle fixture는 item 1의 active readiness helper를 재사용해 bundle 전체를 `$multi_root`에 설치하고 validator를 `PINPOP_ROOT_DIR="$multi_root"`로 실행합니다. Outer repository의 marker나 consumer 파일은 readiness 증거로 사용하지 않습니다.
- 이 item의 `## Verification Plan`은 freshness opt-in 라인을 선언하지 않습니다.

## Merge Safety

- Original source work의 merge safety와 dormant gate 도입은 prior completed W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`의 source, test와 current-state history로 입증합니다.
- 새 evidence-only work PR은 이 work item lifecycle artifact 하나만 변경하고 source, harness, spec, review, sibling work item, `docs/architecture/current-state.md`, application과 외부 상태를 변경하지 않습니다. 선행 item(`verification-digest-contract`)의 새 evidence-only merge를 전제합니다.
- Merge 전에는 artifact branch/PR을 폐기할 수 있습니다. Merge 뒤 evidence 결함은 새 artifact-only material reapproval로 정정합니다. 이 work PR을 standalone revert하면 lifecycle artifact만 `Planned` snapshot으로 돌아가 transition을 깨뜨릴 수 있고 이미 설치된 dormant 또는 이후 active gate는 제거되지 않으므로 rollback 수단으로 사용하지 않습니다.
- Lifecycle gate source 동작을 바꿔야 하면 별도 승인된 source work와 forward fix가 필요합니다.

## Verification Plan

- 신규 counted 케이스 34건(multi-pr-lifecycle). Candidate/evidence 3건 — source와 evidence same commit 통과, split commit 통과, staged/ignored/선택 commit으로 candidate-final entry가 다른 경우 거부. Activation·lower-bound·topology 12건 — actual `git rebase --onto` evidence 수정 0회 통과, legacy exact-base mismatch 진단과 match 통과, disabled direct digest 진입 거부, Approved/V readiness 누락 거부, pre-Approved V, V의 spec/work blob 또는 status mismatch, dependency 구현 전 V, valid lower-bound graph 통과, side-parent/비-ancestor V, second-parent develop merge와 BASE-first topic merge 거부. Projection 4건 — toolchain, dependency scope, 조작 digest/OID, chmod/mode 변화 거부. Evidence·closure 7건 — verifier/reviewer 이후 수정 stale, digest closure 통과, closure digest 변조, own-scope amendment entry mismatch, dependency/toolchain-only entry 변화 통과, closure collision replay 거부. Collision 8건 — after-V rename-out·intermediate revert·amendment·overlapping sibling lost update·unrelated feature overlap 거부, after-V non-overlap sibling과 before-V overlapping sibling 통과, prefix-free legacy 무영향.
- Headline 시나리오는 fixture에서 실제 `git rebase --onto`를 수행해 SHA 재작성 하에서도 evidence 수정 없이 통과함을 증명합니다.
- Active digest fixture는 item 1의 same-root helper와 canonical relative work item path를 사용하고, historical Approved/V readiness도 `$multi_root` Git history 안의 stub bundle만으로 판정되는지 확인합니다.
- Historical introduction의 +34는 prior completed W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f`의 multi-pr 173과 prior completed W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`의 207 및 당시 committed evidence로 확인합니다. 같은 W2 ref의 `docs/architecture/current-state.md`가 dormant gate, marker `disabled-v1`, extended 384, multi-pr 207을 기록하는지도 확인합니다. 새 evidence-only revalidation에서는 `BASE_REF`와 HEAD의 `scripts/harness/tests/run.sh` 및 `docs/architecture/current-state.md` blob·선언 count와 non-artifact source가 같고, current-state가 현행 final active 상태를 정확히 기록하며 `bash scripts/harness/tests/run.sh multi-pr-lifecycle`, `pnpm run harness:test:full`, `pnpm run harness:test`, `pnpm run harness:check`의 fresh actual이 HEAD 선언값과 일치해야 합니다. Historical dormant state로 current-state를 다시 쓰거나 +34를 새 PR base에 다시 더하지 않습니다.
- PR head에서 `pnpm run harness:validate`가 통과함을 확인하고, 기존 케이스가 무수정 통과함을 확인합니다 (AC10).
- Work PR diff의 PP-39 4축 audit, activation/readiness와 `Verification base ref` 소비 지점 repository-wide 검색, `(V, BASE]`/closure replay boundary audit를 수행합니다.

## Verification Results

Result: Pass

- Command: Node 22.13.0 / pnpm 11.10.0 `bash scripts/harness/tests/run.sh multi-pr-lifecycle`
  - Result: Pass — 209/209 cases. Actual rebase, legacy exact-base, activation/readiness와 lower-bound, projection, immutable evidence, closure own-scope/history replay, `(V, BASE]` collision과 material reapproval/evidence-only revalidation case가 모두 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:test:full`
  - Result: Pass — 현재 HEAD 선언값과 같은 391/391 extended cases가 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:test`
  - Result: Pass — 8/8 core lifecycle cases가 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:validate`
  - Result: Pass — 11 specs, 30 work items, 0 execution records가 통과했습니다.
- Command: Historical introduction, prior completed lineage와 current no-drift audit
  - Result: Pass — prior W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f`의 multi-pr 173이 prior W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`에서 207로 증가한 +34와 당시 focused 207/207, extended 384/384 committed evidence를 확인했습니다. Historical W2 current-state는 dormant gate, marker `disabled-v1`, extended 384, multi-pr 207을 기록합니다. Exact base/HEAD `run.sh`, current-state와 non-artifact source는 같고, 현행 current-state는 final W3 blob과 동일한 marker `canonical-key-projection-v1`, extended 391, multi-pr 209, agent-parity 30을 정확히 기록합니다.
- Command: PP-39 four-axis, activation/readiness와 collision boundary audit
  - Result: Pass — 두 `is_first_parent_commit`은 full-consume `git rev-list --first-parent | grep -Fx` 표준형이며 `-q`가 없고 신규 source pipeline diff가 없습니다. Activation/readiness와 `Verification base ref` 소비 지점, `(V, BASE]` 및 closure replay 경계를 확인했고 candidate는 exact base와 동일해 projection 밖 repository input이나 application surface delta가 없으며 외부 상태 command를 실행하지 않았습니다.
- Command: Independent verification by `codex.pinpop-verifier`
  - Result: Pass — prefix-free legacy exact base `7ca2925beb1608274469665f84a09de4887667d4`, Approved/Planned snapshot, Implemented W1 dependency, prior W2 first-parent lineage와 AC7–AC11을 독립 확인하고 focused 209/209, core 8/8, validation 11/30/0, agent parity 3/5와 syntax gate를 재실행했으며 blocking finding이 없습니다.

## Review Results

Result: Pass

- Finding: None — no P0-P3 finding.
- Reviewed snapshot: `3b63b7b9c8223af99a1621d2a03775043eeea489`; exact Approved spec `5e2c525a181ea27537a3e60b25cf4621bfcb7e01`; exact PR/verification base `7ca2925beb1608274469665f84a09de4887667d4`.
- Scope and lineage: Pass — base부터 W2 lifecycle evidence 파일 하나만 변경됐고 reviewed snapshot은 base의 merge 없는 direct child입니다. Prior completed W2 `ccf252d4cf4df6f1d9da1ea0ae9d483cfc4108a0`와 W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f`는 trusted first-parent history에 있으며, dependency W1은 exact base에서 `Implemented`입니다.
- Contract and state: Pass — W2는 freshness opt-in이 없는 prefix-free legacy item이며 `Verification base ref`가 exact PR base와 같습니다. Approved spec, sibling work items, source, harness, application, `docs/architecture/current-state.md`와 `scripts/harness/tests/run.sh`는 base/HEAD에서 unchanged이고 top-level spec은 `Approved`로 유지됩니다.
- Acceptance criteria: Pass — AC7-AC9의 legacy/digest 분기, lower-bound/readiness, merge-free topology, projection/evidence immutability, closure own-scope/history replay와 collision boundary가 focused 209 cases로 확인됐습니다. AC10의 historical 173→207 (+34), AC11의 historical dormant/disabled 384/207 상태와 current final active `canonical-key-projection-v1` 391/209/30 상태도 각각 고정 history와 no-drift blob으로 확인했습니다.
- Verification: Pass — reviewer가 focused lifecycle 209/209, core 8/8, agent parity 3 roles/5 skills, relevant shell syntax와 `git diff --check`를 독립 재실행했습니다. Main의 full 391/391 및 pre-transition validation 11 specs/30 work items/0 executions와 verifier `codex.pinpop-verifier`의 focused/core/static/parity/syntax evidence도 검토했습니다. PP-39 full-consume, atomic activation/readiness, verification-base consumer, `(V, BASE]`와 closure collision boundary audit에 이상이 없습니다.
- Merge safety: Pass — merge 전에는 artifact branch를 폐기할 수 있고, merge 후 evidence 결함은 새 artifact-only material reapproval로 정정해야 합니다. Source 동작 변경은 별도 승인된 source work와 forward fix가 필요하며 standalone W2 revert는 rollback 수단이 아닙니다.
- External state: None — API, data, privacy, migration, credential, network, deploy, paid-provider 또는 기타 외부 상태 command가 도입되거나 실행되지 않았습니다.
- Independence: Pass — reviewer `codex.pinpop-reviewer`는 normalized comparison에서도 approver `u-s-jun`과 다릅니다.
- Residual risk: No new source or runtime risk. Reviewer 기록 전 intermediate snapshot의 static validation은 예상대로 미기록 result/actor/time/evidence만 거부했으며, 이 review evidence commit 뒤 `pnpm run harness:validate`, final `pnpm run harness:check`와 CI를 실행해야 합니다.
- Lifecycle: Work review only — `review.md`, closure 또는 top-level `Reviewed` 전환을 승인하지 않습니다.
