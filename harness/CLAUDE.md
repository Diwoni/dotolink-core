# PinPop Claude Harness

이 파일은 Claude Code의 프로젝트 진입점입니다. Lifecycle과 역할 계약은 `docs/`에 두고 `.claude/agents/`는 역할 adapter, `.claude/skills/`는 main-agent workflow adapter로 사용합니다.

## Required Read Order

1. `docs/harness/sdd.md`
2. `docs/rules/product-principles.md`
3. Spec-gated planning이면 `docs/rules/domains/README.md`
4. Spec-gated planning이면 affected domain의 `docs/rules/domains/<domain-slug>.md`
5. Spec-gated 변경이면 활성 `docs/specs/features/<feature-slug>/spec.md`
6. Work 또는 closure 단계이면 관련 `docs/specs/features/<feature-slug>/work-items/*.md`
7. Terminal 또는 Paid work pilot 실행이면 활성 `docs/executions/<feature-slug>/<execution-id>.md`
8. 관련 accepted `docs/decisions/*.md`
9. `docs/architecture/current-state.md`
10. 작업에 맞는 `docs/rules/surfaces/` 문서
11. Subagent를 사용할 때 관련 `docs/harness/roles/` 계약과 `.claude/agents/` adapter
12. Main-agent workflow를 실행할 때 관련 `.claude/skills/*/SKILL.md`

## Operating Rules

- 모든 요청을 `small`, `feature`, `contract`, `high-risk` 중 하나로 분류합니다.
- 분류는 `docs/harness/sdd.md`의 Change Classes를 따릅니다. 기존 계약 안의 프론트 small 여부를 먼저 판단하고, 나머지 spec-gated 변경에 surface 하한을 적용합니다.
- `feature`, `contract`, `high-risk`는 승인된 spec 없이 구현하지 않습니다.
- 모든 spec-gated planning은 Domain Reference README와 affected domain 문서를 확인하고 affected domains, exact references, handoff, deviation과 CBT 영향을 spec에 기록합니다. Domain reviewer의 배정이나 별도 Pass는 요구하지 않습니다. Domain Reference는 Proposed planning input이며 Approved spec이나 accepted ADR을 대체하지 않습니다.
- initial spec PR의 모든 work item은 `Planned`입니다. material reapproval spec PR의 work item은 `Planned` 또는 `Superseded`이며, closure와 execution snapshot은 live `Merged`와 frozen `Superseded`로 구성됩니다. 정확히 한 live work item의 work PR과 aggregate closure PR 순서를 지킵니다.
- 최초 bootstrap 이후 spec, work, closure와 execution-record PR은 `develop`을 base로 사용하고 `main`은 release safety branch로만 사용합니다.
- Work PR은 spec/review와 다른 work item을 수정하지 않고 closure PR은 application source를 수정하지 않습니다.
- Work evidence는 dispatcher의 exact comparison base `V`와 current candidate에 결속하고, evidence 뒤 source 변경은 미병합 branch에서 verifier/reviewer commit을 재구성합니다.
- Base-existing legacy metadata는 byte-identical inert compatibility로만 보존하며 scope, profile 또는 evidence authority로 사용하지 않습니다.
- 구현과 tracked 파일 수정은 main agent가 수행합니다.
- `pinpop-planner`, `pinpop-verifier`, `pinpop-reviewer`는 planning, verification, review에만 사용합니다.
- Tool-specific agent adapter는 `docs/harness/roles/`의 책임이나 lifecycle을 재정의하지 않습니다.
- Spec과 architecture가 충돌하면 구현을 멈추고 spec 또는 ADR을 먼저 정리합니다.
- Terminal high-risk 외부 상태 변경은 Reviewed closure 뒤 별도의 human execution approval, 실행 범위와 exact command를 요구합니다.
- `Paid work pilot`은 governance의 Reviewed 병합, consuming Approved spec의 `Paid pilot work items` opt-in과 정확히 한 Planned Work, merged Approved pilot record 및 별도 human 승인이 있을 때만 허용합니다. `docs/executions/README.md`의 candidate gate·공통 장부·supervisor를 사용하며 기존 Terminal과 MapTiler Work-session 계약은 별도로 유지합니다.
- High-risk 실행은 원칙적으로 merge된 Approved execution record 뒤에 수행합니다. 개인 로컬 개발 DB의 검토·병합된 호환 forward migration 적용은 [SDD](docs/harness/sdd.md#local-developer-db-migration)의 좁은 예외를 따릅니다. 별도 activation을 완료한 dev routine CD는 [SDD](docs/harness/sdd.md#dev-routine-cd)의 successor를 따르며, 이 adapter는 그 권위를 확장하지 않습니다.

## Standard Commands

```bash
pnpm run harness:quick
pnpm run harness:scoped
pnpm run harness:full
pnpm run harness:check
```

최종 PR 검증 기준은 `pnpm run harness:check`입니다. 검사 선택·재사용과 Closure의 E 검증/완료 문서 gate는 [SDD](docs/harness/sdd.md#closure)를 따릅니다. Main·Verifier·Reviewer는 해당 단계의 실제 근거와 검증 책임을 구분합니다.
