# 푸시 알림

앱이 FCM 토큰을 서버에 등록하면 서버가 FCM으로 미션 이벤트와 마감 알림을 보낸다.
알림 이력은 저장하지 않는다.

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

미션 서비스는 상태를 바꾸는 트랜잭션 안에서 해당 이벤트를 발행한다.

- 생성 시 `MissionCreatedEvent`를 발행한다.
- 등록 요청·재요청 시 `MissionRegistrationRequestedEvent`, 승인·반려 시 각각 `MissionRegistrationApprovedEvent`, `MissionRegistrationRejectedEvent`를 발행한다.
- 완료 인증·재도전 시 `MissionCompletionRequestedEvent`, 승인·반려 시 각각 `MissionCompletionApprovedEvent`, `MissionCompletionRejectedEvent`를 발행한다.

`MissionPushListener`는 커밋된 이벤트만 받아 `pushExecutor`에서 전송한다.

### 새 알림 추가 방법

1. 미션 상태 변경에 따른 알림은 `mission/event`에 이벤트 record를 만들고 상태를 바꾸는 트랜잭션 안에서 발행한다.
2. `PushNotification`에 문구를 만드는 정적 메서드를 추가하고, `NotificationType`에 값을 추가한다.
3. `MissionPushListener`에 `@Async("pushExecutor")`와 `@TransactionalEventListener`를 붙인 메서드를 추가하고, 받는 사람의 user ID를 구해 `PushService.sendToUsers(userIds, notification)`를 호출한다.
   - 부모 → 자녀(예: 승인·반려)는 이벤트에 담긴 자녀 ID를 그대로 넘기면 된다.
   - 자녀 → 부모는 `FamilyService.listParentUserIds(자녀의 familyMemberId)`로 부모를 찾는다.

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
