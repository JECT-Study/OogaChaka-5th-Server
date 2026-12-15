# 미션 완료 승인 보상

같은 가족의 부모가 `POST /api/v1/missions/{id}/completion-decision`에 `{"approved": true}`를 보내
`VERIFICATION_REQUESTED` 미션을 처음 완료할 때 담당 자녀에게 지급한다.
등록 승인, 완료 인증 요청, 반려에는 지급하지 않는다. 반려 후 재도전은 새 인증 요청이며, 그 요청의 첫 승인 때 지급한다.

- 포인트: `PointService.earn(childId, rewardPoint, TASK_REWARD, TASK, missionId)`로 잔액과 적립 원장을 함께 기록한다.
  0점 미션은 양수만 받는 포인트 원장을 생략한다. 경험치는 정상 지급한다.
- 경험치: `CharacterService.grantMissionExp(childId)`가 `app.character.exp-per-mission-min`부터 `max`까지의
  정수를 균등하게 뽑는다(양끝 포함). 현재 설정은 8~12이고 누적 성장 경계는 BABY 60 / JUVENILE 260 / ADULT 600이다.
  서비스가 설정에 따라 단계를 바꾸고 첫 부화 시각을 보존한다.
- 정상 온보딩은 승인 전 자녀 캐릭터가 존재한다는 제품 정책을 전제로 한다. 예외적 누락은 기존
  `CHARACTER_NOT_FOUND` 오류로 승인 전체를 롤백한다. 승인 도중 캐릭터를 만들거나 포인트만 지급하지 않는다.
  현재 서버는 가족 생성과 캐릭터 생성 API가 분리되어 있다. 기존 자녀도 본인 인증으로
  `POST /api/v1/characters`에 `{"name": "차근이"}`를 보낸 뒤 같은 인증 요청을 다시 승인받을 수 있다.
  자녀 가족 구성원이어야 하며 이름은 앞뒤 공백을 제거한 1~30자다. 이미 캐릭터가 있으면 중복 생성할 수 없다.

## 트랜잭션과 동시성

완료 상태·완료 시각, 자녀 잔액·포인트 원장, 경험치·단계·부화 시각, 미션 승인 이력을 하나의 트랜잭션에서 처리한다.
캐릭터 누락, 포인트·경험치 오버플로, 이력 저장이나 커밋 실패는 전부 롤백한다. 기존 인증 이력과 사진은 남는다.
미션 이벤트는 기존처럼 이력 저장 뒤 발행하고 푸시는 커밋 후 리스너가 처리한다.

미션 행을 먼저 잠그고 상태를 검증하므로 중복·동시 재승인은 `MISSION_INVALID_STATUS`이며 추가 지급이 없다.
그 뒤 사용자 행, 캐릭터 행 순으로 잠근다. 같은 자녀의 다른 미션 승인과 포인트 사용도 사용자 행에서 직렬화된다.
포인트와 캐릭터 서비스는 잠금 조회로 최신 잔액·경험치를 읽으며, 이미 잠근 엔티티의 미반영 변경은 유지한다.
현재 다른 보상·구매 경로는 사용자 행을 잠근 뒤 미션 행을 잠그지 않는다.

컨트롤러에서 호출하면 `READ COMMITTED`로 시작해 캐릭터 범위의 간격 잠금을 피한다.
기존 트랜잭션 안에서 호출하면 해당 트랜잭션의 격리 수준을 따른다. 미션 승인 경로는 미션을 일반 조회로 먼저 읽지 않는다.
잔액만 바꾸던 `UserService.addPoint`와 직접 JPQL 가산 경로는 제거했다.

과거 완료 미션을 소급 지급하지 않는다. 별도 보상 수령 API나 상태, 새 스키마·수치 정책은 추가하지 않는다.

## 근거와 검증

- [포인트 계약 #19](https://github.com/JECT-Study/OogaChaka-5th-Server/pull/19): 양수 적립과 원장 참조.
- [캐릭터 계약 #20](https://github.com/JECT-Study/OogaChaka-5th-Server/pull/20): 경험치 지급 서비스와 잠금 순서.
  PR 본문의 예전 수치 대신 현재 `CharacterExpProperties`와 `application.properties`를 사용한다.
- [승인 경로 #22](https://github.com/JECT-Study/OogaChaka-5th-Server/pull/22): 기존 즉시 지급 흐름, 원장 누락 및 0점 원장 생략 리뷰.
- [푸시 #26](https://github.com/JECT-Study/OogaChaka-5th-Server/pull/26),
  [인증샷 #27](https://github.com/JECT-Study/OogaChaka-5th-Server/pull/27): 기존 커밋 후 알림과 이미지 이력을 유지한다.

`MissionRewardIntegrationTest`는 Testcontainers의 격리 MySQL 8.4에 전체 Flyway 마이그레이션을 적용한다.
정상 승인·미지급 경로, 인증샷 재도전, 0점, 중복·동시 승인과 다른 미션의 동시 적립,
이전 조회 스냅샷, 누락·오버플로·커밋 전 실패의 롤백, 성장 경계 및 커밋 후 이벤트를 검증한다.
Docker가 없으면 기존 공통 테스트 설정에 따라 MySQL 테스트는 건너뛴다.
