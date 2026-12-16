# 실제 spec 5건 읽는 법

서비스 레포에서 쓴 spec·work item·review를 옮긴 것입니다. 문의 번호와 작업 세션 번호만 지웠고 나머지는 원문입니다. 문서 안의 경로·PR·커밋은 비공개 레포 기준이라 열리지 않습니다.

```
사람과 AI가 문제·범위·AC를 정리  →  spec.md       (사람이 승인해야 구현 시작)
구현을 병합 가능한 단위로 나눔    →  work-items/   (고칠 수 있는 파일을 Path scope로 고정)
구현과 다른 역할이 근거를 대조    →  Verification Results · review.md
```

## 처음 볼 문서

**[공유 409 반복 수정](native-share-grant-conflict-recovery/spec.md)** — 사용자 문의에서 시작해 원인, 요구사항, 검증까지 한 번에 이어집니다.

1. `Intent`: 지표로 확인한 사실, 코드로 확인한 고착 경로, 아직 모르는 것을 나눠 적었습니다.
2. `Non-goals`: 이번에 고치지 않을 API·DB·인프라를 먼저 못 박았습니다.
3. `Approval reference`: 수동 QA 단계를 옮기려고 다시 승인받은 이유가 남아 있습니다. AI가 범위나 검증 방법을 스스로 바꿀 수 없습니다.
4. [work item](native-share-grant-conflict-recovery/work-items/implement-share-grant-conflict-recovery.md)의 `Verification Results`: 독립 verifier가 첫 후보를 Fail(범위 밖 파일 수정, 통합 테스트 부족), 다음 후보를 Partial로 판정했습니다. 고친 뒤의 후보만 Pass 근거로 썼습니다.

## 전체 목록

| spec | 등급 | 볼 점 |
|---|---|---|
| [공유 409 반복 수정](native-share-grant-conflict-recovery/spec.md) | contract | 사용자 문의 → 원인 → 요구사항, 재승인 2번, verifier의 Fail 기록 |
| [Kakao 호출 강제 취소 제거](kakao-inflight-natural-timeout/spec.md) | contract | 구현 전에 JDK timeout을 실측한 `Planning evidence`, 시간 예산 요구사항(R2·R3), [review](kakao-inflight-natural-timeout/review.md) |
| [공유 링크 자동 저장](native-share-ready-auto-save/spec.md) | high-risk | 기능 하나를 [서버](native-share-ready-auto-save/work-items/implement-server-auto-save.md) → [앱](native-share-ready-auto-save/work-items/connect-native-hybrid-completion.md) work item으로 나누고 의존 순서를 고정, 구버전 앱 호환 |
| [provider별 동시성 제어](place-resolution-provider-scoped-concurrency/spec.md) | high-risk | 동시성 한도·불변식을 요구사항으로 고정 |
| [검증 근거 재사용 규칙](harness-evidence-freshness/spec.md) | contract | 하네스 자체를 고친 spec. 무관한 병합 때문에 재검증이 반복되던 문제 |

새 문서는 [templates/](../templates/)의 양식에서 시작합니다.
