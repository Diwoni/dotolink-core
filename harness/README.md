# AI 에이전트 개발 하네스 (SDD)

도토링크는 AI 코딩 에이전트(Claude Code·Codex)에게 구현 대부분을 맡겨 개발했습니다. 에이전트는 빠르지만, 요청보다 넓게 고치거나 검사를 건너뛰고 "끝났다"고 보고하기도 합니다. 그래서 **사람이 승인한 범위 안에서만 구현되고, 검증은 실제 근거로만 통과하는** 절차를 문서와 CI 검사로 만들었습니다. 이 폴더는 그 하네스의 규칙과 구현 일부입니다.

운영 규모: feature spec 366개 · work item 655개 (팀 전체 레포 기준, 2026-12).

## 흐름

```
요청 ─▶ 위험도 분류 ─┬─ small ────────────────▶ 단일 PR + 관련 검사
                    │
                    └─ feature / contract / high-risk
                         │
                         ▼
               spec PR (사람 승인 필수)
                         │  Status: Approved + 승인자·시각·근거
                         ▼
               work PR (work item 1개씩)
                 구현: main agent
                 검증: verifier subagent ── AC와 실제 실행 로그
                 검토: reviewer subagent ── contract·high-risk만
                         │
                         ▼
               closure PR (소스 변경 없음, 병합 SHA 기록)
                         │
                         ▼  high-risk만
               execution record (외부 상태 변경은 별도 사람 승인)
```

## 핵심 규칙과 이유

| 규칙 | 왜 | 어디 |
|---|---|---|
| 변경을 `small`·`feature`·`contract`·`high-risk` 4등급으로 나누고 등급마다 문서·승인 무게를 다르게 둔다 | 모든 변경에 같은 절차를 걸면 작은 수정도 막히고, 결국 절차를 우회하게 된다 | [sdd.md · Change Classes](sdd.md#change-classes) |
| 승인되지 않은 spec은 구현하지 않는다 | 에이전트가 계약(API·DB·보안)을 임의로 바꾸지 못하게 | [CLAUDE.md](CLAUDE.md), [sdd.md · Approved](sdd.md#approved) |
| work item마다 `Path scope`를 선언하고, 범위 밖 파일을 고치면 CI가 막는다 | "고치는 김에" 넓어지는 변경을 리뷰 전에 차단 | [validate-pr-lifecycle.mjs](scripts/validate-pr-lifecycle.mjs), [sdd.md · Work Item Lifecycle](sdd.md#work-item-lifecycle) |
| 구현은 main agent만, planner·verifier·reviewer subagent는 읽기 전용 | 구현한 쪽이 스스로 검증하지 않게 역할을 분리 | [roles/](roles/), [agents/](agents/) |
| 실행하지 못한 필수 검사는 성공으로 치지 않는다 | 에이전트의 "통과했습니다" 보고 대신 실제 로그를 근거로 | [roles/verifier.md](roles/verifier.md) |
| 검증 근거를 비교 기준 커밋(`V`)과 현재 후보 소스에 묶는다 | 무관한 develop 변경 때문에 검증을 다시 돌리는 PR을 없애고, 소스가 바뀌면 근거를 반드시 다시 만들게 | [sdd.md · Work Evidence](sdd.md#work-evidence), [candidate-identity.mjs](scripts/candidate-identity.mjs), [예시 spec](examples/harness-evidence-freshness/spec.md) |
| 바뀐 경로로 surface를 판정해 필요한 검사만 고른다 | 문서 한 줄 수정에 전체 테스트를 돌리지 않게 | [classify-changes.sh](scripts/classify-changes.sh) |
| 유료 API·마이그레이션·배포는 리뷰를 끝낸 뒤 별도 실행 승인을 받는다 | 되돌리기 어려운 외부 상태 변경을 코드 병합과 분리 | [sdd.md · High-risk Execution](sdd.md#high-risk-execution) |

## 폴더

```
CLAUDE.md        에이전트가 가장 먼저 읽는 진입점 (읽는 순서, 운영 규칙)
sdd.md           lifecycle·승인 gate·역할 분리의 원본 규칙
roles/           planner · verifier · reviewer 역할 계약 (도구와 무관)
agents/          위 계약을 Claude Code subagent 문법으로 연결한 adapter
skills/          plan → implement → verify → review → pre-PR check 워크플로
scripts/         CI 검증기 일부
                   classify-changes.sh      바뀐 경로로 surface·검사 범위 판정
                   validate-pr-lifecycle.mjs spec/work/closure PR 규칙·Path scope 대조
                   candidate-identity.mjs    비교 기준·후보 커밋 식별자 고정
                   check-secrets.sh          비밀값 커밋 차단
examples/        실제로 승인·구현·종료된 spec 2건 (spec · work item · review)
                   place-resolution-provider-scoped-concurrency  provider별 permit 변경
                   harness-evidence-freshness                    검증 근거 결속 규칙
```

스크립트는 원래 레포의 다른 검사 모듈을 import하므로 이 폴더만으로는 실행되지 않습니다. 구조와 판정 로직을 읽는 용도입니다.
