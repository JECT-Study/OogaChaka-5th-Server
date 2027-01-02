# 미션 전체·진행 중·종료 조회

`GET /api/v1/missions`와 `GET /api/v1/missions/summary`는 `date`를 생략하면
로그인 사용자가 속한 가족의 전 기간을 조회한다. 기존 가족 단위 열람 권한을 그대로 사용하므로
같은 가족의 다른 자녀도 같은 목록을 보고, 다른 가족의 미션은 포함하지 않는다.
목록은 미션 ID 오름차순이며 페이지네이션은 없다.
시작일 또는 종료일이 없는 불완전한 기간은 기존 날짜 조회와 동일하게 목록과 요약 모두에서 제외한다.

| 조건 | 의미 |
| --- | --- |
| `date=2026-12-19` | 시작일 ≤ 지정일 ≤ 종료일인 미션. 양 끝을 포함한다. 생략·빈 값은 기간 제한 없음 |
| `statuses=TODO&statuses=REJECTED` | 저장 상태의 합집합. 다른 조건과는 교집합. 생략·빈 목록은 기존 기본 상태 |
| `view=ALL` | 배정된 미션 전체. `PROPOSED`, `PROPOSAL_REJECTED` 제외 |
| `view=IN_PROGRESS` | `VERIFICATION_REQUESTED`, 또는 마감이 지나지 않은 `TODO`·`REJECTED` |
| `view=ENDED` | `COMPLETED`, 또는 마감이 지난 `TODO`·`REJECTED` |

화면 분류는 요청한 `date`와 무관하게 서버의 **한국 오늘 날짜(Asia/Seoul)**를 사용한다.
마감일 당일까지 진행 중이며 다음 날 00:00에 종료된다. 완료는 마감 전후 모두 종료이고,
인증 후 승인 대기는 마감 후에도 진행 중이다. 마감 후 인증 반려는 `REJECTED`로 저장되고 종료에 해당한다.
응답의 `status`는 저장 상태를 그대로 반환한다. 조회로 상태·인증 이력·포인트를 변경하지 않는다.

시작일은 생성·승인한 날로 정하는 기존 계약이다. 미래 시작일 데이터도 날짜 없는 전체에 포함하며,
진행 중 분류는 기존 클라이언트의 상태·종료일 판정처럼 시작일로 제한하지 않는다.
미래 미션 전용 대기 상태 정책은 확정되지 않았다.

기존 호출의 의미를 보존하기 위해 `view`를 생략한 목록은 `PROPOSAL_REJECTED`만 기본 제외하고
`PROPOSED`를 포함한다. 요약은 기본적으로 두 제안 상태를 모두 제외한다.
명시한 `statuses`는 각각의 기본 상태를 대체한다. 명시한 `view`는 제안 상태를 항상 제외한다.
기본 목록과 기본 요약은 `PROPOSED` 포함 여부 때문에 건수가 다를 수 있다.
건수를 비교할 때는 같은 날짜 범위에서 **동일한 `view` 또는 동일한 비어 있지 않은 `statuses`를 명시**하고,
함께 적용하는 나머지 조건(`date`, `statuses`, `view`)도 같게 보낸다.
제안 상태를 포함하려는 기존 호출은 `view`를 보내지 않는다.

```http
GET /api/v1/missions?view=ALL
GET /api/v1/missions?view=IN_PROGRESS
GET /api/v1/missions?view=ENDED
GET /api/v1/missions/summary?view=ALL
GET /api/v1/missions/summary?view=IN_PROGRESS
GET /api/v1/missions/summary?view=ENDED

GET /api/v1/missions?date=2026-12-19&statuses=TODO&statuses=REJECTED&view=IN_PROGRESS
GET /api/v1/missions/summary?date=2026-12-19&statuses=TODO&statuses=REJECTED&view=IN_PROGRESS

GET /api/v1/missions?date=2026-12-19
GET /api/v1/missions?statuses=PROPOSAL_REJECTED
```

요약의 `total`은 같은 조건의 건수, `completed`는 그중 저장 상태가 `COMPLETED`인 건수,
`incomplete`는 나머지 건수다. `incomplete`는 진행 중 건수가 아니며 종료된 미인증도 포함한다.

인증·등록 요청 목록의 날짜 선택, 저장 상태 조건, 마지막 해당 요청 이력 내림차순 정렬은 그대로다.
요청 이력이 없는 과거 미인증 TODO는 인증 목록에 나오지 않으므로 오늘 미션과 인증 목록을 합치는 대신
전체·진행 중·종료 화면에서는 위 목록 API를 사용한다. 기존 프론트의 날짜 필수 훅과 화면 필터는 별도 연동이 필요하다.

성공은 `200 OK`와 기존 `ApiResponse` 형식이다. 잘못된 날짜·상태·view는 `400 INVALID_REQUEST`,
가족 미가입은 `404 FAMILY_NOT_FOUND`, 비로그인은 기존 인증 정책에 따라 `401`이다.
