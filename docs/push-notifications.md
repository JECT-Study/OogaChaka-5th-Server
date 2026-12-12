# 푸시 알림

앱이 FCM 토큰을 서버에 등록하면 서버가 FCM으로 미션 이벤트와 마감 알림을 보낸다.
알림 이력은 저장하지 않는다.

## 계정 전체 푸시 수신 설정

부모·자녀 모두 로그인한 **본인 계정 하나**의 설정을 조회·변경한다. 사용자 ID를 요청으로 받지 않는다.
이 설정은 해당 계정의 모든 기기에 적용되며 토큰 등록·해제, 기기 수, OS 알림 권한과 독립적이다.
마케팅·약관 동의로 사용하지 않는다. 끄더라도 토큰은 삭제하지 않으므로 다시 켜면 기존 기기로 발송한다.

```http
GET /api/v1/users/me/push-preference
Authorization: Bearer <access-token>
```

```json
{"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"enabled":true}}
```

```http
PUT /api/v1/users/me/push-preference
Authorization: Bearer <access-token>
Content-Type: application/json

{"enabled":false}
```

성공 시 HTTP 200과 같은 응답 구조의 `data.enabled`에 저장한 값을 반환한다. `enabled`는 필수이며
같은 값으로 반복 요청해도 성공한다. 부모가 자녀의 계정 설정을 대신 바꾸는 API는 제공하지 않는다.

| 실패 조건 | HTTP | code |
| --- | --- | --- |
| 인증 헤더 없음 | 401 | `UNAUTHORIZED` |
| 잘못된 JWT·refresh 토큰 사용 | 401 | `AUTH_TOKEN_INVALID` |
| 만료된 access 토큰 | 401 | `AUTH_TOKEN_EXPIRED` |
| `enabled` 생략·null, 해석 불가능한 값, 잘못된 JSON·빈 본문 | 400 | `INVALID_REQUEST` |
| 인증된 사용자 ID에 해당하는 계정 없음 | 404 | `USER_NOT_FOUND` |

기본값을 별도로 정한 제품 근거는 저장소에서 찾지 못했다. 종전에는 등록 토큰이 있는 모든 사용자에게
발송했으므로 그 동작을 보존하도록 **기존·신규 사용자 모두 `true`**를 사용한다. 사용자 생성 경로
`User.create`·`User.createChild`와 DB 기본값이 같으며, V10이 기존 사용자도 `true`로 채운다.
설정은 `users.push_enabled`에 영속화되며 앱 재시작이나 토큰 재등록으로 초기화되지 않는다.
사용자 엔티티는 변경한 컬럼만 갱신해 다른 사용자 정보 변경과 수신 설정 변경이 서로의 값을 덮어쓰지 않게 한다.

현재 미션 발송 경로는 `MissionService.recordAndPublishEvent` → `MissionEvent`
→ `MissionPushListener.onMissionEvent`(커밋 후 `pushExecutor` 비동기)
→ `PushService.sendToUsers` → `PushSender` → FCM이다. 등록 요청·재요청과 완료 인증·재도전은
같은 가족 부모 전원에게, 생성·등록 승인/반려·완료 승인/반려는 담당 자녀에게 보낸다.
`MissionDeadlinePushScheduler.sendDeadlineReminders`도 같은 `PushService`를 거쳐 담당 자녀에게 보낸다.
최신 dev의 수신자 선택과 알림 이름·문구를 유지한다. 공통 서비스는 기기를 조회한 후 **전송기 호출 직전 기기 소유자의 설정을 조회**한다.
이벤트 발행 시점의 설정이나 액터의 설정을 사용하지 않는다. 비활성 수신자만 있으면 전송기 호출은 0회다.
기존 비동기 리스너는 외부 읽기 트랜잭션을 공유하지 않으므로 기본 읽기 전용 트랜잭션에서 설정을 조회한다.
이미 전송기로 넘긴 요청을 회수하지는 않는다. 새 발송 경로도 `PushService.sendToUsers`를 사용한다.

`V10__add_user_push_preference.sql`은 미션·프로필과 빌드 복구(#22·#23·#25)가 병합된 dev의 V9 다음에 배포한다. V7 → V8 → V9 → V10 순서를
지키며 기존 마이그레이션과 체크섬을 유지한다. 현재 브랜치는 dev의 V1~V9를 포함하므로 빈 DB도 이 순서로 전진한다.
V7·V8·V9가 없는 이전 분리본에서 V10을 먼저 적용한 DB에 선행 마이그레이션이 나중에 자동으로 안전하게 적용된다고
가정하지 않는다. 이전 푸시 V6.1·V9가 적용된 시험 DB나 공유 DB는 이 브랜치로 재사용하거나 repair·초기화하지 않는다.

## 디바이스 등록·해제 API

로그인 직후, 앱 시작, FCM 토큰 갱신 때마다 등록을 보낸다. 같은 토큰을 다시 보내도 행이 늘지 않고,
다른 계정으로 로그인하면 소유자만 바뀐다. `devicePlatform`은 `ANDROID`, `IOS`, `WEB` 중 하나이며 대소문자를 구분하지 않는다(`Capacitor.getPlatform()` 값을 그대로 보내도 된다).

```http
PUT /api/v1/push/registrations
Authorization: Bearer <access-token>

{"token":"<FCM registration token>","devicePlatform":"IOS"}
```

로그아웃할 때는 access 토큰을 지우기 **전에** 해제를 보낸다. 서버의 인증 로그아웃은 FCM 토큰을 모르기 때문이다.
본인 소유 토큰만 지우며, 없는 토큰이어도 성공한다.

```http
DELETE /api/v1/push/registrations
Authorization: Bearer <access-token>

{"token":"<FCM registration token>"}
```

토큰 원문은 AES로 암호화해 저장하고, 중복 검사는 HMAC `token_hash`로 한다.

## 보내는 알림

| 알림 | 제목 | 본문 | 받는 사람 | 발행 시점 | data type |
| --- | --- | --- | --- | --- | --- |
| 미션 등록 요청 | 우가차차 | `{자녀닉네임}님이 '{미션명}' 미션을 요청했어요. 내용을 확인해주세요.` | 담당 자녀와 같은 가족의 부모 전원 | 자녀가 등록 요청·재요청 | `MISSION_REGISTRATION_REQUESTED` |
| 미션 완료 인증 요청 | 우가차차 | `{자녀닉네임}님이 '{미션명}' 완료 인증을 보냈어요. 확인해주세요.` | 담당 자녀와 같은 가족의 부모 전원 | 자녀가 완료 인증·재도전 | `MISSION_COMPLETION_REQUESTED` |
| 미션 생성 | 피엠핑 | `왔어요~ 왔어! 새로운 미션이 왔어요~~` | 담당 자녀 | 부모가 미션 생성 | `MISSION_CREATED` |
| 미션 등록 승인 | 피엠핑 | `수락 성공!! 내가 제안한 '{미션명}' 미션 부모님이 승인하셨어용! 바로 고고!` | 담당 자녀 | 부모가 등록 요청 승인 | `MISSION_REGISTRATION_APPROVED` |
| 미션 등록 반려 | 피엠핑 | `아쉽지만 ㅠㅠ 수락 실패… 이유를 보러 가볼까요?` | 담당 자녀 | 부모가 등록 요청 반려 | `MISSION_REGISTRATION_REJECTED` |
| 미션 완료 승인 | 피엠핑 | `미션 완료! 성공~~ 정말 대단해!!!! ` | 담당 자녀 | 부모가 완료 인증 승인 | `MISSION_COMPLETION_APPROVED` |
| 미션 완료 반려 | 피엠핑 | `아쉽게 미션 실패ㅠㅠ… 다시 한번 더 도전하러 가볼까요???` | 담당 자녀 | 부모가 완료 인증 반려 | `MISSION_COMPLETION_REJECTED` |
| 마감 5시간 전 | 피엠핑 | 무작위로 하나 선택<br>`미션 시간이 얼마 안 남았는데 잊은건 아니지..? ㅠㅠㅠㅠ`<br>`미션 시간 얼마 안 남았어요. 당장 달려가볼깡?` | 종료일이 오늘이고 `TODO`·`REJECTED`인 미션의 담당 자녀 | 매일 19:00(Asia/Seoul) 스케줄러 | `MISSION_DEADLINE_APPROACHING` |

앱은 알림을 누르면 `data.type`과 문자열 `data.missionId`로 화면을 연다.

자녀가 상품을 구매했을 때 부모에게 보내는 알림은 보상 마켓(5-32) 범위로 아직 미구현이다. 문구는 `{자녀명}님이 '{상품명}'을 구매했어요. 상품을 전달한 뒤 지급 완료를 눌러주세요.`이다.

### 미션 서비스 연결 방법

미션 서비스는 상태를 바꿀 때마다 같은 트랜잭션 안에서 이력을 남기고 `MissionEvent` 하나를 발행한다.
이벤트의 `action`(`MissionActionType`)으로 어떤 변경인지 구분한다.

`MissionPushListener.onMissionEvent`는 커밋된 이벤트만 받아 `pushExecutor`에서 전송한다.
`action`별로 누구에게 어떤 알림을 보낼지는 이 메서드의 `switch` 한 곳에 모여 있다.

### 새 알림 추가 방법

1. `PushNotification`에 문구를 만드는 정적 메서드를 추가하고, `NotificationType`에 값을 추가한다.
2. 미션 상태 변경에 따른 알림이면 `MissionPushListener.onMissionEvent`의 `switch`에 `action`을 하나 추가한다.
   - 자녀에게 보내면 `sendToChild`, 부모에게 보내면 `sendToParents`를 쓴다.
3. 미션 밖의 알림이면 받는 사람의 user ID를 구해 `PushService.sendToUsers(userIds, notification)`를 호출한다.
   가족 구성원은 `FamilyService.listUserIds(familyId, 역할)`로 찾는다.

## 실패 처리

- FCM이 `UNREGISTERED`(앱 삭제 등)라고 답한 토큰만 삭제한다. 일시 장애나 설정 오류로 실패한 토큰은 남긴다.
- 실패한 푸시는 다시 보내지 않는다.

## 서버 설정

`application.properties`에서 설정한다.

| 설정 | 설명 |
| --- | --- |
| `app.fcm.enabled` | `true`면 FCM으로 보낸다. `false`면 Firebase 키 없이 앱이 뜨고 푸시는 로그만 남긴다 |
| `app.fcm.service-account-json` | Firebase 콘솔에서 받은 서비스 계정 JSON을 `ENC(...)`로 암호화한 값 |

서비스 계정 키를 교체할 때는 저장소 루트에서 아래처럼 암호화한다. 암호화 도구는 입력을 한 줄만 읽으므로
`jq -c`로 JSON을 한 줄로 줄여서 넘긴다.

```sh
./gradlew -q jasyptEncrypt -Pvalue="$(jq -c . <서비스계정>.json)"
```

## 앱(Capacitor) 준비

1. Firebase 프로젝트에 Android 패키지 ID와 iOS 번들 ID를 등록하고 각 앱에 Firebase 설정 파일을 넣는다.
2. iOS는 APNs 인증 키(.p8)를 Firebase 콘솔에 올리고 Xcode에서 Push Notifications를 켠다.
3. iOS에서 기본 `@capacitor/push-notifications`가 주는 값은 APNs 토큰이다.
   서버에는 Firebase Messaging 연동으로 얻은 **FCM 토큰**을 보내야 한다.
4. Android 13 이상은 알림 권한을 요청한다.
