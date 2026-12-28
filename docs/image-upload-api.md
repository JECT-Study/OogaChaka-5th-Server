# 이미지 업로드와 보호된 읽기

이미지는 도메인 요청에 `multipart/form-data`로 보내며, 별도의 선업로드 API나 이미지 ID 연결 API는 없다.
로그인한 사용자가 세 진입점의 권한 검사를 통과하면 원본 바이트·검증된 Content-Type·크기·가로/세로·업로더 ID·생성 시각을 MySQL에 저장한다.
프로필 또는 미션 이력의 이미지 ID 연결까지 같은 DB 트랜잭션으로 처리한다.

| 진입점 | 메서드·경로 | `request` JSON 파트 | 요청 권한 |
| --- | --- | --- | --- |
| 본인 프로필 사진 | `PATCH /api/v1/users/me` | `{}` 또는 `{"nickname":"구름"}` | 현재 부모 또는 가족 미소속 기존 사용자. 자녀는 403 |
| 새 자녀 프로필 사진 | `POST /api/v1/families` | `{"childNickname":"차카"}` | 가족 미소속 기존 사용자. 요청자를 부모로 등록하고 새 자녀 사용자·가족 구성원을 생성. 이미 소속되어 있으면 역할과 관계없이 409 |
| 미션 완료 인증샷 | `POST /api/v1/missions/{id}/completion-requests` | `{}` 또는 `{"message":"다 읽었어요"}` | 현재 같은 가족의 담당 자녀, 상태 TODO 또는 REJECTED |

각 요청은 `request`(Content-Type `application/json`)와 `file`(필수 파일) 파트를 모두 보낸다.
자녀 생성 전에는 자녀 userId가 필요하지 않으며, 서버가 새 사용자 ID를 만든 뒤 그 프로필에 연결한다. 업로더는 인증된 부모다.
현재 모델의 자녀 생성 진입점은 가족 생성이다. 기존 부모가 자녀를 추가하거나 기존 타인 계정을 자녀로 지정하는 API를 새로 만들지 않는다.
이전처럼 자녀 초대코드로 입장하면 미리 생성된 그 자녀 계정에 연결된다.

## 호출 예시

```js
async function upload(method, path, request, file, accessToken) {
  const form = new FormData();
  form.append("request", new Blob([JSON.stringify(request)], {type: "application/json"}));
  form.append("file", file);
  const response = await fetch(path, {
    method,
    headers: {Authorization: `Bearer ${accessToken}`},
    body: form
  });
  // 브라우저가 boundary를 넣으므로 Content-Type 헤더를 직접 지정하지 않는다.
  if (!response.ok) throw await response.json();
  return (await response.json()).data;
}

const me = await upload("PATCH", "/api/v1/users/me", {nickname: "구름"}, parentFile, parentToken);
const family = await upload("POST", "/api/v1/families", {childNickname: "차카"}, childFile, parentToken);
await upload("POST", `/api/v1/missions/${missionId}/completion-requests`, {message: "다 읽었어요"}, proofFile, childToken);
```

프로필 응답의 `profileImageUrl`, 가족 응답 구성원의 `profileImageUrl`은 `/api/v1/images/{id}` 형식이다.
미션 완료 요청 응답은 기존 `MissionResponse`(missionId·title·rewardPoint·status·startDate·endDate)를 유지한다.
사진 주소는 미션 상세의 `completionImageUrl` 또는 미션 이력의 `imageUrl`에서 읽는다.
같은 가족의 자녀라도 해당 미션 담당자가 아니면 이미지 본문은 읽지 못한다.

```js
const response = await fetch(me.profileImageUrl, {
  headers: {Authorization: `Bearer ${parentToken}`}
});
if (!response.ok) throw await response.json();
const objectUrl = URL.createObjectURL(await response.blob());
imageElement.src = objectUrl;
// 해당 이미지 사용을 마치거나 바꿀 때 URL.revokeObjectURL(objectUrl)를 호출한다.
```

이 주소는 공개 정적 URL이나 서명 URL이 아니다. `<img src="/api/v1/images/...">`만으로는 Bearer 헤더를 보낼 수 없으므로 위처럼 인증 fetch 후 Blob URL로 표시한다.
경로는 서버 기준 상대 주소이며 API 서버가 별도 출처이면 프런트의 API base URL과 결합한다.

## 허용 파일과 HTTP 응답

- PNG(`image/png`), JPEG(`image/jpeg`)만 허용한다. 확장자·원본 파일명은 판정에 쓰거나 저장하지 않는다.
- 빈 파일은 400, 최대 크기는 **5,242,880바이트(5 MiB), 포함**이다. 파일 또는 전체 multipart 크기 초과는 413 `IMAGE_TOO_LARGE`다.
- 전체 multipart 한도는 6,291,456바이트(파일 한도 + JSON·헤더 여유 1 MiB)다. 실제 request JSON 필드의 길이 검증은 그대로 적용한다.
- 실제 디코딩한 형식과 선언된 Content-Type이 달라지거나, 손상·위장된 이미지이면 400 `INVALID_REQUEST`다. 허용하지 않는 Content-Type은 415 `UNSUPPORTED_MEDIA_TYPE`다.
- JSON `request` 파트의 Content-Type도 `application/json`이어야 한다. 파트 형식 누락·미지원은 415이고, 파트 자체가 없거나 JSON이 깨지면 400이다.
- 가로·세로 각각 1~4096픽셀이다. 헤더에서 크기를 먼저 확인하고 실제 픽셀 디코딩도 검증한다. 원본 바이트를 재인코딩하지 않는다.
- 인증되지 않은 요청은 401, 역할·담당자 실패는 기존 403, 다른 가족/없는 미션은 기존 404, 미션 상태 충돌은 기존 409다.
- `GET /api/v1/images/{id}`는 PNG/JPEG 원본 바이트·검증된 `Content-Type`·`Content-Length`·`Content-Disposition: inline`·`X-Content-Type-Options: nosniff`·`Cache-Control: no-store, private`를 반환한다. 오류는 기존 공통 JSON 형식이다.
- 이미지 조회는 현재 프로필 본인 또는 현재 같은 가족 구성원, 미션의 현재 가족 부모 또는 담당 자녀에게만 허용된다. 이미지 ID·URL·업로더 ID를 안다는 사실로 권한이 생기지 않는다. 없거나 연결되지 않았거나 권한이 없으면 모두 404다.

기존 마켓과 같은 Servlet 파일 5 MiB·전체 요청 6 MiB 한도를 유지하며, V11 CHECK의 파일 상한도 5 MiB다.
기존 `/api/v1/images/market-items/{id}`·`/api/v1/images/market-orders/{id}`와 LocalImageStorage는 변경하지 않는다.
새 읽기 경로는 한 개 ID 구간만 사용하므로 마켓 읽기와 겹치지 않으며, 마켓 상대 URL도 기존 문자열 입력으로 허용한다.
초과 응답은 기존 공통 처리기의 413 `IMAGE_TOO_LARGE`와 기존 code·message·data 형식을 사용한다.
`image_content.content`는 64 KiB를 넘는 원본을 담는 `MEDIUMBLOB`이고 DB CHECK도 1~5,242,880바이트를 제한한다.
MySQL `max_allowed_packet`과 앞단 프록시의 요청 한도는 6,291,456바이트 요청 및 SQL 전송 오버헤드를 수용해야 한다. 이 값이 더 낮은 환경은 배포 시 맞춰야 한다.
로컬 실제 검사는 기존 MySQL 8.4의 패킷 한도를 확인하고 정확히 5 MiB인 파일의 HTTP→DB→HTTP 왕복도 실행한다.

## 기존 JSON 호출과 재시도

기존 `application/json` 호출은 유지한다. 본인 프로필·자녀 생성의 URL은 여전히 선택 항목이고, 미션 JSON 완료 요청은 기존처럼 `imageUrl`이 필수다.
기존 외부 URL과 `book.jpg` 같은 종전 상대 파일명도 그대로 저장·반환한다. 서버는 외부 URL의 내용을 가져오지 않는다.
본인 프로필의 생략/null 항목은 변경하지 않는다. multipart와 URL을 동시에 지정하면 400이다.
서버가 발급하는 `/api/v1/images/{id}` 상대 경로를 기존 URL 필드로 보내는 것은 본인/타인 이미지 구분 없이 400이다(인코딩·점 경로 표현 포함).
외부 절대 URL은 같은 경로를 포함해도 기존처럼 저장한다. 이 프로젝트는 보호 이미지 주소에 origin을 발급하지 않으므로 외부 호스트를 API 서버로 추정하지 않는다.
URL의 다른 경로·쿼리에 같은 문자열이 있거나 상대 파일명에 공백·퍼센트 등이 있어도 그것만으로 거절하지 않는다.
이미지 연결은 DTO의 임의 ID가 아닌 서버가 이번 파일로 만든 ID에만 설정된다. 읽기 권한도 URL 문자열이 아닌 FK ID 연결로 검사한다.

파일 검증 실패·권한 실패·DB 실패는 도메인 변경·메타데이터·본문을 함께 롤백한다. 실패한 이미지 ID나 임시 공개 URL을 반환하지 않는다.
미션 실패 시 상태·이력·포인트는 유지되고 커밋 후 푸시 이벤트도 실행되지 않는다. 보상은 기존처럼 부모 승인 때 한 번만 지급한다.
자녀 생성에서는 이미지 INSERT/연결을 flush한 뒤 Redis 초대코드를 발급하므로 이미지 저장 실패가 코드를 남기지 않는다.
Redis는 DB와 별도 저장소여서 이후 최종 DB 커밋 자체가 실패하면 기존 초대코드 로직처럼 최대 48시간의 코드 잔여 가능성은 있다. 대응 자녀가 없으므로 해당 코드로 입장·이미지 조회는 할 수 없다.

성공 응답을 잃은 경우 먼저 본인 프로필·내 가족·미션 상세를 재조회한다. 본인 프로필 업로드 재시도는 새 이미지로 교체하며 이전 본문은 함께 삭제한다.
가족 생성 재시도는 이미 소속되었다면 409, 미션 인증 재시도는 이미 VERIFICATION_REQUESTED이면 409다.
반려 후 인증 재도전은 새 사진을 새 이력에 남기며 이전 이력의 사진도 허용된 사용자가 계속 읽을 수 있다.
단독 선업로드가 없으므로 정상 API는 미연결 이미지를 커밋하지 않는다. 미연결 데이터가 별도로 존재하더라도 업로더를 포함해 읽기는 허용하지 않는다.

## 저장·조회

V11은 `image_file`(메타데이터), `image_content`(본문)와 `users.profile_image_id`, `mission_hist.image_id`를 추가한다.
기존 URL 행은 바꾸지 않는다. 프로필·가족·미션·이력 엔티티는 바이트 본문과 ORM 연관을 맺지 않아 목록에서 본문을 조회하지 않는다.
이미지 읽기는 현재 연결과 가족 권한을 확인하는 별도 조회 뒤 해당 본문만 읽는다. 권한 없는 요청은 본문 조회를 실행하지 않는다.
동시 본인 프로필 교체는 기존 포인트 흐름과 같은 `UserService.lockUser` 행 잠금으로 직렬화해 먼저 올린 본문이 미연결로 남지 않도록 한다.

일반 회귀 검사는 `./gradlew test --no-daemon --max-workers=1`다. 실제 이미지 fixture는 `src/test/resources/images/`에 있다(직접 생성한 PNG/JPEG, large.png는 64 KiB 초과).
multipart 파트 바인딩은 설치된 Spring Framework 7.0.10(Boot 4.1.2)의 `@RequestPart`/`MultipartFile`을 사용한다.
참고: [Spring Framework 7.0 multipart 문서](https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-methods/multipart-forms.html).


## 부모의 자녀 프로필 변경

현재 같은 가족의 이용 가능한 부모는 `PATCH /api/v1/families/me/children/{id}`에서 자녀 사용자 ID를 대상으로 닉네임·사진을 각각 또는 함께 변경한다. JSON의 생략 필드는 유지하고 명시한 null·공란은 400이다. multipart는 필수 JSON `request`와 PNG/JPEG `file`을 받으며 URL·파일 동시 지정은 400이다. file의 미지원 Content-Type은 415, 지원하는 PNG/JPEG의 손상·실제 형식 불일치는 400으로 구분한다. 사진 초기화·자녀 삭제는 지원하지 않는다. 실패 시 두 값을 함께 보존하며 가족 재조회 뒤 필요한 필드만 재시도한다. [입력별 계약](account-withdrawal.md)을 참고한다.
