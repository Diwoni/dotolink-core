# Work Item: Verification digest 계약과 정적 검증

Status: Merged
Feature slug: `harness-evidence-freshness`
Work ID: `verification-digest-contract`
Approved spec ref: 5e2c525a181ea27537a3e60b25cf4621bfcb7e01
Surfaces: repository
Path scope: docs/architecture/current-state.md, docs/harness/sdd.md, docs/specs/README.md, scripts/harness/render-verification-digest.sh, scripts/harness/tests/lib.sh, scripts/harness/tests/multi-pr-lifecycle.sh, scripts/harness/tests/run.sh, scripts/harness/validate-work-items.sh, scripts/harness/verification-digest-policy.sh
Acceptance criteria: AC1, AC2, AC3, AC4, AC5, AC6
Depends on: N/A
Owner: u-s-jun
Merged ref: 7ca2925beb1608274469665f84a09de4887667d4
Verification base ref: 5e2c525a181ea27537a3e60b25cf4621bfcb7e01
Verification result: Pass
Verified by: codex.pinpop-verifier
Verified at: 2026-07-30T18:55:09Z
Review result: Pass
Reviewed by: codex.pinpop-reviewer
Reviewed at: 2026-07-30T19:02:21Z

## Scope

- `docs/harness/sdd.md`에 repository-hardcoded exact marker `Canonical key projection freshness activation: disabled-v1`을 추가합니다. Policy와 두 validator가 허용하는 값은 `disabled-v1`과 `canonical-key-projection-v1`뿐이며 환경변수/CLI override, missing·duplicate·unknown marker를 허용하지 않습니다.
- 신규 sourced library `scripts/harness/verification-digest-policy.sh`(flat 배치, `digest_` prefix): activation marker parser, heading·opt-in line·path line·entry line 상수, `digest_optin_declared`, `digest_parse_file`, `digest_record_keys`, `digest_key_has_traversal`, `digest_key_intersects_feature_tree`, `digest_canonical_keys`를 제공합니다. Dependency graph는 white/gray/black cycle pre-pass로 fail-closed 처리한 뒤 target을 seed하고 work ID를 enqueue할 때 visited 처리하는 선언 순서 BFS를 사용하며, dependency `Path scope`와 기존 amendment parser를 재사용합니다. `digest_entry`는 `git ls-tree <tree-ish> -- "${key%/}"` 앞 3필드, 빈 출력 `absent`, 다중행 fail-closed이고 `digest_render_section`이 canonical block을 렌더링합니다.
- 신규 `scripts/harness/render-verification-digest.sh`: 인자는 canonical root-relative work item path 하나뿐이며 옵션이 없습니다. Nonblank `PINPOP_ROOT_DIR`을 physical canonical root로 우선하고 미설정이면 wrapper repository root로 fallback하며 caller cwd는 무시합니다. 선택한 root와 physical Git top-level이 정확히 같아야 하고 marker, work/dependency/toolchain path, HEAD/worktree, Git directory와 object DB를 모두 같은 root에서 해석합니다. Absolute path, `.`, `..`, duplicate slash와 trailing slash가 있는 work item path는 거부합니다. `mktemp -d` 아래 object directory와 initially-nonexistent index path를 만들고 absolute real DB 및 caller의 기존 alternates를 read-only alternate로 보존합니다. `GIT_OPTIONAL_LOCKS=0`, `core.splitIndex=false`, `core.fsmonitor=false`, `core.untrackedCache=false` 환경의 `read-tree HEAD`, `add -A`, `write-tree`로 candidate를 만들고 success/failure/signal trap으로 정리합니다. Real Git directory/object DB/index/worktree를 변경하지 않으며 candidate가 final partial commit과 같다는 보장은 하지 않습니다.
- `scripts/harness/validate-work-items.sh`: `expected_headings`의 세 번째 flag와 `## Verification Plan` 직후 삽입, `validate_shape`의 동적 구성, 신규 `validate_verification_digest`가 R1 activation/opt-in 정합표와 위치, R2 incomplete block 포함 문법, R3 cycle-safe 열거·교차 거부·malformed dependency amendment, R4 entry를 검사합니다. `disabled-v1`에서는 모든 freshness prefix와 digest heading을 전역 거부하고, active marker는 현재 worktree에 `validate-pr-lifecycle.sh` digest-gate anchor와 role·skill·parity readiness가 모두 있는 fixture에서만 수용합니다. `expected_metadata_keys`, `static_contract`, `validate_approved_snapshot`, Planned·Superseded lifecycle 분기는 무변경입니다.
- `scripts/harness/tests/lib.sh`의 pre-PR bootstrap fixture cp 목록에 policy library를 추가합니다.
- `scripts/harness/tests/multi-pr-lifecycle.sh`의 `prepare_multi_pr_fixture`는 baseline commit 전에 fixture SDD에 exact `disabled-v1` marker를 추가합니다. Active digest case 전용 non-counted setup helper는 lifecycle gate anchor, verifier role, Codex/Claude implement/verify skill 4파일과 parity-enforcement stub을 `$multi_root`에 먼저 설치한 뒤 marker를 active로 전환합니다. Validator와 renderer는 `PINPOP_ROOT_DIR="$multi_root"` 및 canonical root-relative work item path로 실행합니다.
- `docs/harness/sdd.md`와 `docs/specs/README.md`에 disabled foundation, activation 전 opt-in 거부, 섹션 문법, Approved static opt-in, cycle-safe canonical key 열거와 toolchain 제외 근거표, 교차 거부, candidate 산출 절차와 renderer 격리/한계, changed-surface/projection/manual 3층 보장을 명문화하며 "재검증 불필요" 또는 전체 surface fresh 주장을 포함하지 않습니다.
- `docs/architecture/current-state.md`를 foundation 설치·activation disabled와 item 1 merge 뒤 실제 test count로 갱신합니다.
- Gate 판정 로직(`validate-pr-lifecycle.sh`)은 이 item에서 변경하지 않습니다.
- 신규와 수정 코드는 PP-39 표준형만 사용하고 audited exclusion을 회귀시키지 않습니다.
- 이 item의 `## Verification Plan`은 freshness opt-in 라인을 선언하지 않습니다.

## Merge Safety

- Original source work의 merge safety와 disabled foundation 도입은 prior completed W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f`의 source, test와 current-state history로 입증합니다.
- 새 evidence-only work PR은 이 work item lifecycle artifact 하나만 변경하고 source, harness, spec, review, sibling work item, `docs/architecture/current-state.md`, application과 외부 상태를 변경하지 않습니다. 선행 dependency가 없습니다.
- Merge 전에는 artifact branch/PR을 폐기할 수 있습니다. Merge 뒤 evidence 결함은 새 artifact-only material reapproval로 정정합니다. 이 work PR을 standalone revert하면 lifecycle artifact만 `Planned` snapshot으로 돌아가 transition을 깨뜨릴 수 있고 이미 설치된 foundation은 제거되지 않으므로 rollback 수단으로 사용하지 않습니다.
- Foundation source 동작을 바꿔야 하면 별도 승인된 source work와 forward fix가 필요합니다.

## Verification Plan

- 기존 Approved snapshot positive는 baseline SDD의 disabled marker와 prefix-free legacy 통과를 함께 증명하도록 강화하며 신규 count로 계산하지 않습니다. 신규 counted 케이스 41건(multi-pr-lifecycle)은 기존 분류를 유지합니다. Activation·문법·상태 14건 — complete active fixture의 Implemented 정상 통과, active Planned/Superseded without digest 정상형, active marker의 lifecycle/consumer readiness 누락 거부, code fence 내부 exact marker 무시와 fence 밖 1회 계산, Planned/Superseded digest 거부, duplicate section, 비정형/incomplete block, opt-in 미선언 section, opt-in Implemented section 누락, 비정규·중복·plan 밖 opt-in, disabled opt-in/section 거부, missing·duplicate·unknown activation 거부. Entry 5건 — 형식 위반, mode `160000`, mode·type 불일치 거부, `absent`와 Approved static contract 동등성 통과. Key 열거 15건 — traversal·중복·누락·잉여·순서, dependency scope/amendment/transitive 누락, malformed amendment, diamond BFS 통과/DFS 또는 재-enqueue 순서 거부, toolchain 누락, lifecycle 교차, direct cycle와 multi-node cycle bounded 거부. Renderer 7건 — `$multi_root` 밖 cwd에서 `PINPOP_ROOT_DIR="$multi_root"` round-trip과 hardcoded key 열, physical Git top-level/same-root provenance 및 absolute·noncanonical input 거부, staged index/worktree와 candidate edge matrix, existing alternate/object DB 보존, split-index real Git-dir 전체 file set/bytes 불변, fsmonitor 미실행, forced failure/signal cleanup. Active readiness helper와 root/path 추가 assertion은 기존 counted case 안에서 검증하며 count를 추가하지 않습니다.
- Historical introduction의 +41은 original verification base `10fbf92c34ebe2922fc8a73696fd938491054088`의 multi-pr 132와 prior completed W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f`의 173 및 당시 committed evidence로 확인합니다. 같은 W1 ref의 `docs/architecture/current-state.md`가 foundation installed, marker `disabled-v1`, extended 350, multi-pr 173을 기록하는지도 확인합니다. 새 evidence-only revalidation에서는 `BASE_REF`와 HEAD의 `scripts/harness/tests/run.sh` 및 `docs/architecture/current-state.md` blob·선언 count와 non-artifact source가 같고, current-state가 현행 final active 상태를 정확히 기록하며 `bash scripts/harness/tests/run.sh multi-pr-lifecycle`, `pnpm run harness:test:full`, `pnpm run harness:test`, `pnpm run harness:check`의 fresh actual이 HEAD 선언값과 일치해야 합니다. Historical disabled state로 current-state를 다시 쓰거나 +41을 새 PR base에 다시 더하지 않습니다.
- PR head에서 `pnpm run harness:validate`가 통과하고 기존 케이스가 무수정 통과함을 확인합니다 (AC5).
- Renderer는 caller cwd와 무관하게 지정 fixture root만 사용하고 marker/artifact/Git state의 single-root provenance를 유지하는지, 실행 전후 staged index, worktree, real object DB와 real Git directory file set/bytes가 동일하고 alternate가 보존되며 fsmonitor hook과 temp residue가 없는지 확인합니다 (AC4).
- Work PR diff의 PP-39 4축 audit를 수행합니다.

## Verification Results

Result: Pass

- Command: Node 22.13.0 / pnpm 11.10.0 `bash scripts/harness/tests/run.sh multi-pr-lifecycle`
  - Result: Pass — 209/209 cases. Activation/opt-in 정합, digest 문법·entry·key 열거, renderer 격리, legacy/digest lifecycle, collision, material reapproval와 evidence-only revalidation case가 모두 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:test:full`
  - Result: Pass — 현재 HEAD 선언값과 같은 391/391 extended cases가 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:test`
  - Result: Pass — 8/8 core lifecycle cases가 통과했습니다.
- Command: Node 22.13.0 / pnpm 11.10.0 `pnpm run harness:validate`
  - Result: Pass — 11 specs, 30 work items, 0 execution records가 통과했습니다.
- Command: Historical introduction, prior completed lineage와 current no-drift audit
  - Result: Pass — `10fbf92c34ebe2922fc8a73696fd938491054088`의 multi-pr 132가 prior W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f`에서 173으로 증가한 +41과 committed Pass evidence를 확인했습니다. Exact base/HEAD `run.sh`와 `current-state.md` blob 및 non-artifact source는 같고, current-state는 W3 final active blob과 동일한 marker `canonical-key-projection-v1`, extended 391, multi-pr 209, agent-parity 30을 정확히 기록합니다.
- Command: PP-39 four-axis, scope와 residual freshness audit
  - Result: Pass — 두 `is_first_parent_commit`은 full-consume `git rev-list --first-parent | grep -Fx` 표준형이며 `-q`가 없고 신규 source pipeline diff가 없습니다. Work candidate는 exact base와 동일해 projection 밖 repository input이나 미실행 application surface delta가 없고 외부 상태 command를 실행하지 않았습니다.
- Command: Independent verification by `codex.pinpop-verifier`
  - Result: Pass — legacy exact-base `5e2c525a181ea27537a3e60b25cf4621bfcb7e01`, Approved/Planned snapshot, prior W1 first-parent lineage와 AC1–AC6을 독립 확인하고 focused 209/209, core 8/8, validation 11/30/0과 base gate를 재실행했으며 blocking finding이 없습니다.

## Review Results

Result: Pass

- Finding: None — no P0-P3 finding.
- Reviewed snapshot: `df983f3aa39fe109c49e70888305f778c197a3d7`; exact Approved/PR base `5e2c525a181ea27537a3e60b25cf4621bfcb7e01`.
- Scope and lineage: Pass — only W1 lifecycle evidence changed; prior completed first-parent W1 `cf723e3d1af50e0b9aa20c7a00569c2117bdb63f` makes evidence-only revalidation eligible, and the prefix-free legacy Verification base ref equals the exact PR base.
- Contract and state: Pass — the Approved spec, Planned siblings, source, harness, application, review artifact and current-state are unchanged; historical 132→173 (+41) provenance remains separate from the final active 391/209/30 state.
- Verification: Pass — AC1–AC6 verifier evidence covers focused 209/209, full 391/391, core 8/8, Planned-candidate validation 11/30/0, exact-base lifecycle gate, no-drift and PP-39 full-consume audit.
- Merge safety: Pass — discard the artifact branch before merge if needed; after merge correct evidence through a new artifact-only material reapproval rather than standalone-reverting W1, while source behavior changes require a separately approved forward fix.
- External state: None — no API/data/privacy/migration/deploy/credential or other external-state command was introduced or executed.
- Residual risk: No new source/runtime risk; final `pnpm run harness:check` and CI remain mandatory after committing this reviewer evidence.
- Lifecycle: Work PR review only; this does not authorize `review.md`, closure, or top-level `Reviewed`.
