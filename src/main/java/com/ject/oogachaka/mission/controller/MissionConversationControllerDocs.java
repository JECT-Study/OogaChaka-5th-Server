package com.ject.oogachaka.mission.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.mission.dto.MissionTextRequest;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.dto.MissionTimelineResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "미션 대화", description = "미션별 문자 저장·인증 이력 순차 조회와 인증된 실시간 구독")
public interface MissionConversationControllerDocs {

    @Operation(summary = "미션 문자 전송·같은 문자 재시도",
        description = """
            미션 생성·자녀 제안 뒤 GET /api/v1/missions/{id}/timeline으로 기존 내용을 확인하고 이 API로 일반 문자를 전송한다. 사진 인증은 기존 completion-requests API를 사용한다.
            Bearer 인증 필수. 현재 같은 가족의 이용 가능한 보호자 전원과 담당 자녀만 가능하다. 형제자매·다른 가족·다른 가족으로 재가입한 계정·삭제된 미션은 404 MISSION_NOT_FOUND로 구별하지 않는다. 가족 미소속은 404 FAMILY_NOT_FOUND다. 탈퇴·이용 중지는 인증 정책에 따라 401 AUTH_TOKEN_INVALID다.
            JSON 본문과 clientMessageId, text 두 필드가 필수다. 생략 기본값은 없다. clientMessageId는 전송 전에 클라이언트가 저장한 1~64자 ASCII 영숫자와 . _ : -이며 대소문자를 구별한다. text는 최대 1000 유니코드 코드 포인트이고 공백·제어·형식·변형 선택자·빈 채움 문자만 있는 본문과 잘못된 유니코드는 400이다. 정상 이모지 조합의 ZWJ·변형 선택자를 제거하지 않으며 본문 공백·줄바꿈을 정규화하지 않는다. senderUserId·역할·시각·사진 등 다른 필드는 400이다.
            PROPOSED·PROPOSAL_REJECTED·TODO·VERIFICATION_REQUESTED·REJECTED·COMPLETED에서 전송한다. 제안자는 이미 담당 자녀이며 제안 반려 뒤에도 양쪽이 대화한다. 실제 담당 자녀가 없거나 현재 같은 가족의 자녀가 아니면 404다. 마감 뒤·인증 반려 뒤·완료 뒤에도 허용한다. 제안 피드백·상태·조건 버전·인증 허용 기한·수정/삭제·승인/지급 동작은 바꾸지 않는다.
            현재 권한과 미션을 잠금 안에서 다시 확인한 뒤 미션·인증된 발신자·clientMessageId로 중복을 확인한다. 같은 키·같은 본문은 응답 유실 뒤와 동시 재전송에도 원래 ID·서버 시각·미션 순번으로 200 응답한다. 같은 키·다른 본문은 409 IDEMPOTENCY_KEY_CONFLICT다. 다른 키 또는 다른 발신자는 별도 문자다. 삭제·탈퇴 뒤의 재시도는 기존 응답도 반환하지 않는다.
            성공 시 TEXT 항목 1건을 반환한다. senderNickname은 같은 가족에서 현재 조회 가능한 활성 발신자의 현재 닉네임이고 탈퇴·조회 불가·다른 가족이면 null이다. 과거 닉네임을 저장하지 않는다. 미션 상태·완료 시각·인증 횟수·기존 인증 사진·포인트·원장·XP는 바꾸지 않으며 새 푸시를 보내지 않는다. 저장 실패는 문자와 순번 증가를 함께 취소한다.
            예: clientMessageId=phone-a-1, text=다 했어요를 보낸 뒤 응답이 없으면 두 값을 그대로 재전송한다. 내용을 수정해서 보내려면 새 키를 만든다. 401은 재인증 후 권한을 확인하고, 404는 전송을 중단한다. 409 키 충돌은 저장된 본문을 확인한다. 500·연결 끊김은 타임라인 재조회와 같은 키 재시도로 확인한다.
            """,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "새 문자 또는 동일한 저장 결과", useReturnTypeSchema = true,
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"id":81,"missionId":10,"sequence":3,"kind":"TEXT","senderUserId":8,"senderRole":"CHILD","senderNickname":"자녀","createdAt":"2026-12-29T00:01:02.123456Z","text":"다 했어요","clientMessageId":"phone-a-1","historyId":null,"actionType":null,"imageUrl":null}}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 누락·공백·길이·문자열·지원하지 않는 필드 오류"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHORIZED / AUTH_TOKEN_INVALID / AUTH_TOKEN_EXPIRED"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "MISSION_NOT_FOUND / FAMILY_NOT_FOUND"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_CONFLICT"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "415", description = "UNSUPPORTED_MEDIA_TYPE: application/json 필요"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "INTERNAL_SERVER_ERROR: 재조회 후 같은 키·본문으로 재시도")
    })
    ApiResponse<MissionTimelineItem> sendText(@Parameter(hidden = true) Long userId,
        @Parameter(description = "미션 또는 자녀 제안 ID", required = true, example = "10") Long id, MissionTextRequest request);

    @Operation(summary = "문자와 미션 이력 순차 조회",
        description = """
            같은 가족의 현재 이용 가능한 보호자 전원과 실제 담당 자녀가 Bearer 인증으로 조회한다. 제안·제안 반려·완료 뒤에도 가능하다. 실제 담당 자녀가 없거나 현재 같은 가족의 자녀가 아닌 경우, 형제자매·타 가족·다른 계정 재가입·삭제 뒤에는 404로 차단한다. 이용 중지는 401이다.
            V15 설치 후 생성된 미션 이력과 문자만 통합한다. 과거 행을 옮기지 않으므로 최초 적용 전에 이력 부재를 확인하는 배포 절차가 필요하다. senderNickname은 현재 같은 가족에서 조회 가능한 발신자만 제공하고 그 외에는 null이다. 이미 받은 표시 이름은 이후 변경 시 GET 재조회로 갱신한다. id는 필수 미션 ID다. cursor는 선택이며 생략하면 처음부터 조회한다. size는 선택이며 생략 기본 30, 최솟값 1·최댓값 100이다. 잘못된 커서·다른 미션 커서·존재하지 않는 순번·범위 밖 size는 400 INVALID_QUERY_PARAMETER다. 입력 파싱 실패는 400 INVALID_REQUEST다.
            items는 미션 내 sequence 오름차순이다. kind=TEXT는 일반 문자, HISTORY는 미션 이력 ID·행동·메시지·사진 URL을 보존한다. ID와 UTC 서버 시각·발신자 ID·당시 역할·순번을 반환한다. 탈퇴 뒤에도 원래 발신자 ID·역할을 보존하며 현재 안전하게 조회 가능한 발신자 닉네임만 senderNickname으로 제공한다. 그 외에는 null과 당시 역할로 표시하며 null만으로 탈퇴를 확정하지 않는다. 시각 대신 순번으로 병합하고 ID 또는 순번으로 클라이언트 중복 표시를 막는다. 일반 문자는 기존 histories API 응답에는 추가하지 않는다.
            다음 페이지는 응답의 nextCursor를 그대로 전달한다. hasMore=true면 즉시 다음 페이지를 읽는다. false나 빈 결과여도 nextCursor를 저장하고 재접속·수동 새로고침에서 같은 커서를 사용하면 그 이후 새 항목만 얻는다. 최초부터 다시 읽으면 클라이언트가 저장한 항목을 ID로 병합한다. 동시 전송·승인과 페이지 경계에서도 낮은 순번이 뒤늦게 커밋되어 누락되지 않도록 서버가 직렬화한다.
            조회는 상태·인증·보상을 바꾸지 않는다. 자격과 삭제를 직렬화하려고 가족·미션 배타 잠금을 짧게 유지하므로 같은 가족의 다른 조회/전송·탈퇴가 기다릴 수 있다. 페이지는 최대 100개이고 트랜잭션 안에서 외부 호출을 하지 않는다. 사진의 /api/v1/images/{id}는 기존처럼 Bearer 인증으로 읽는다. 실시간 수신은 별도 timeline/stream SSE를 사용한다. 읽음·일반 사진 전송·새 푸시는 제공하지 않는다.
            """,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "미션 순번 오름차순 페이지. 빈 items도 성공", useReturnTypeSchema = true,
            content = @Content(mediaType = "application/json", examples = {
                @ExampleObject(name = "일반_문자_페이지", summary = "문자 한 건 이후 커서를 저장한다", value = """
                    {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"items":[{"id":81,"missionId":10,"sequence":3,"kind":"TEXT","senderUserId":8,"senderRole":"CHILD","senderNickname":"자녀","createdAt":"2026-12-29T00:01:02.123456Z","text":"다 했어요","clientMessageId":"phone-a-1","historyId":null,"actionType":null,"imageUrl":null}],"nextCursor":"djE6MTA6Mw","hasMore":false}}
                    """),
                @ExampleObject(name = "빈_페이지", summary = "새 항목이 없어도 같은 커서로 재접속한다", value = """
                    {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"items":[],"nextCursor":"djE6MTA6Mw","hasMore":false}}
                    """),
                @ExampleObject(name = "혼합_이력과_다음_커서", summary = "size=3으로 생성·문자·인증을 읽고 nextCursor로 계속 조회한다", value = """
                    {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"items":[{"id":79,"missionId":10,"sequence":1,"kind":"HISTORY","senderUserId":7,"senderRole":"PARENT","senderNickname":"보호자","createdAt":"2026-12-29T00:00:00Z","text":null,"clientMessageId":null,"historyId":19,"actionType":"CREATED","imageUrl":null},{"id":80,"missionId":10,"sequence":2,"kind":"TEXT","senderUserId":8,"senderRole":"CHILD","senderNickname":"자녀","createdAt":"2026-12-29T00:01:00Z","text":"다 했어요","clientMessageId":"phone-a-1","historyId":null,"actionType":null,"imageUrl":null},{"id":81,"missionId":10,"sequence":3,"kind":"HISTORY","senderUserId":8,"senderRole":"CHILD","senderNickname":"자녀","createdAt":"2026-12-29T00:02:00Z","text":"인증했어요","clientMessageId":null,"historyId":21,"actionType":"COMPLETION_REQUESTED","imageUrl":"/api/v1/images/00000000-0000-0000-0000-000000000001"}],"nextCursor":"djE6MTA6Mw","hasMore":true}}
                    """)
            })),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "INVALID_QUERY_PARAMETER / INVALID_REQUEST"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHORIZED / AUTH_TOKEN_INVALID / AUTH_TOKEN_EXPIRED"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "MISSION_NOT_FOUND / FAMILY_NOT_FOUND"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "INTERNAL_SERVER_ERROR: 마지막으로 받은 nextCursor로 재조회")
    })
    ApiResponse<MissionTimelineResponse> timeline(@Parameter(hidden = true) Long userId,
        @Parameter(description = "미션 ID", required = true, example = "10") Long id,
        @Parameter(description = "직전 응답의 nextCursor. 생략하면 처음부터") String cursor,
        @Parameter(description = "페이지 크기. 생략 30, 1~100", schema = @Schema(defaultValue = "30", minimum = "1", maximum = "100")) Integer size);
    @Operation(summary = "미션 타임라인 실시간 구독·재개",
        description = """
            POST /messages와 GET /timeline에 쓰는 같은 Bearer access 인증을 Authorization 헤더로 전달한다. URL에 토큰을 넣지 않는다. 사진은 기존 completion-requests 인증 API로만 보내며 문자·인증·반려 사유·재인증·승인·완료 뒤 문자를 공통 순번으로 받는다.
            같은 가족의 현재 활성 보호자 전원과 실제 담당 자녀만 제안·제안 반려·재제안·배정·마감·인증 반려·완료 뒤에도 구독한다. 상태·인증 허용 기한·사진·지급·포인트·XP를 바꾸지 않는다. 읽음·안 읽은 수·문자 푸시·일반 사진·반복은 제공하지 않는다.
            cursor와 Last-Event-ID는 선택이며 둘 다 생략하면 순번 1부터 재생한다. 둘 다 있으면 같아야 한다. 다른 미션·변조·없는 순번은 400이다. 권한을 먼저 확인하므로 타 가족·형제자매·삭제된 미션은 커서와 무관하게 404다. 초기 인증 오류는 401이다.
            event: timeline의 data는 POST와 같은 SUCCESS 응답의 항목이다. id는 그 항목까지 수신한 미션 전용 커서다. 연결 사이에 저장된 항목도 재생하므로 클라이언트는 missionId·sequence로 중복을 제거하고 완전한 이벤트를 처리한 뒤 마지막 id를 저장한다. Last-Event-ID 헤더 또는 cursor로 재연결한다. GET nextCursor도 같은 형식이다. 조회 뒤 구독까지의 항목은 같은 커서 뒤에서 이어 읽는다.
            닉네임은 전달을 준비할 때 현재 자격으로 조회한다. 안전하게 조회할 수 없으면 null과 당시 역할을 사용한다. 이미 전달된 이름을 소급 수정하는 이벤트는 없고 GET으로 갱신한다. 헤더를 지정할 수 없는 기본 EventSource 대신 Authorization 헤더와 스트림 읽기를 지원하는 클라이언트를 사용한다.
            공유 DB의 커밋된 항목을 약 1초 간격으로 조회하므로 인스턴스가 달라도 같은 순서를 재생한다. 원복된 항목은 전달하지 않는다. 네트워크는 정확히 한 번 배달을 보장하지 않으므로 순번 기반 병합이 필요하다. 읽는 짧은 트랜잭션 밖에서 비차단 출력하며 연결당 한 프레임만 보관한다.
            앱 수준 연결 수명은 120초이고 이벤트가 없으면 약 15초마다 주석 heartbeat를 보낸다. 이 SSE 요청의 컨테이너 비동기 타임아웃만 135초이며 전역 설정은 바꾸지 않는다. 프레임 생성부터 10초가 지나면 일부 전송 진척이 있어도 점검 시 종료하며 토큰 만료·권한 상실·접속 오류·서버 종료에도 정리한다. 프로세스 활성 구독 상한은 64개다. 인증·미션 접근·커서가 유효한 네 번째 자기 구독만 가장 오래된 자기 연결 하나를 교체한다. 다른 사용자 연결은 닫지 않는다. 전체 상한이나 종료 중이면 409 CONFLICT다. 종료 시작부터 신규 구독을 거절하고 정상 종료 대기 전에 기존 연결과 예약 작업을 해제한다. 마지막 write 뒤 출력 준비가 안 되면 flush를 보류하고 같은 프레임을 이어 쓴다. 전송 중 교체·종료는 종료 의사만 표시하며 전송 주체가 출력과 자원·응답 종료를 한 번만 마무리한다. 만료와 현재 자격은 대기·전달 때마다 재확인한다. 이미 전송 중인 바이트는 회수할 수 없으며 확인 뒤 철회가 경합하면 연결을 닫고 마지막으로 처리한 id로 재구독해 응답 코드를 확인한다.
            200 시작 뒤 오류는 민감한 사유나 항목을 더 보내지 않고 EOF로 종료한다. EOF만으로 토큰 만료나 권한 상실을 단정하지 않고 다음 구독 응답의 JSON 코드에 아래 규칙을 적용한다. 프록시가 버퍼링하거나 유휴 연결을 먼저 끊을 수 있어 실제 배포 경로에서 검증이 필요하다.
            재개는 마지막으로 완전히 처리한 순번의 id 직후부터다. 해당 연결에서 처리한 이벤트가 0건이면 그 연결을 시작한 최초 커서(Last-Event-ID 또는 cursor)로 재개하며 처음에 둘 다 생략했다면 다시 생략한다. 부분 프레임·heartbeat·종료 알림은 커서를 옮기지 않는다. 60초는 요청·갱신 시작이 아닌 HTTP 200과 text/event-stream으로 SSE 응답이 정상 연결된 시점부터 단조 시계로 계산한다.
            교체 시 출력 가능한 경우 event: stream-end, data: {"reason":"replaced","reconnect":false}를 보낸다. 명시적 교체 종료(reconnect:false), 권한 상실, 계정 전환·로그아웃 및 사용자 닫기는 연결 지속 시간과 무관하게 먼저 자동 재연결을 중단하고 예약을 취소한다. AUTH_TOKEN_EXPIRED 이외의 401과 모든 404도 중단한다.
            위 중단 사유가 없고 구독 응답이 401 AUTH_TOKEN_EXPIRED일 때만 동일 로그인 세션 전체가 SSE·다른 API의 갱신 요청 하나를 공유한다. 이미 진행 중인 갱신을 기다리며 같은 refresh로 따로 요청하지 않는다. POST /api/v1/auth/refresh 성공 시 새 access·refresh로 함께 교체하고 위 재개 커서로 한 번 재구독한다. 정상 갱신 후 재구독은 연속 실패 횟수에 넣지 않고 임의 초기화도 하지 않는다. 갱신 응답의 401 거절은 AUTH_TOKEN_EXPIRED를 포함해 자동 재시도를 멈추고 재로그인하며, 새 토큰으로도 401이면 중단한다. 갱신 중 일시 통신 단절·서버 장애는 같은 공유 갱신 하나와 아래 기존 한정 복구 절차를 적용한다. 갱신과 재구독은 같은 짧은·느린 예산을 쓰며 별도 갱신 반복이나 추가 횟수는 없다. 새 토큰으로 구독이 정상 응답(200 text/event-stream)이 되면 갱신 복구 상태가 끝나지만 이 응답만으로 실패나 느린 재시도 횟수를 초기화하지 않는다. 갱신 중 계정 전환·로그아웃이 시작되면 결과와 예약을 폐기하고 같은 계정 ID로 다시 로그인해도 이전 로그인 상태의 결과를 적용하지 않는다.
            위 중단·갱신 대상이 아닌 정상 만료나 60초 이상 안정 연결 뒤 이유 없는 종료는 연속 실패 횟수를 0으로 초기화하고 위 재개 커서로 다시 구독한다. 별도 만료 이벤트는 없으며 120초 정상 만료가 반복돼도 재구독을 계속한다. 짧은 연속 실패만 지수 백오프(예: 1·2·4초)로 자동 재시도 최대 3회 뒤 수동 재시도나 실제 복구 계기를 기다린다. 단순 연결 성공(HTTP 200)이나 이벤트 한 건·heartbeat·재생 항목만으로 실패 횟수를 초기화하지 않는다.
            실제 화면 복귀·네트워크 복구 때는 중단 사유가 없을 때 한 번 다시 시도한다. 짧은 자동 재시도 3회를 모두 쓴 뒤 마지막 실패가 연결 거절·502·503·504인 경우에만 활성 화면에서 기존 느린 재시도(매번 25~35초 무작위 간격, 같은 장애당 최대 3회)로 넘어간다. 갱신과 재구독이 이 횟수도 공유하며 추가 예산은 없다. 느린 재시도 횟수는 정상 연결된 시점부터 60초 안정 후 초기화하며, 200·항목 한 건·오류 응답만으로 초기화하지 않는다. 소진 후 수동 재시도나 실제 복구 계기를 기다리고 복구 신호의 한 번 시도도 실패하면 다음 실제 신호를 기다린다. 신호를 반복 생성해 예산을 새로 만들거나 원인 불명 EOF·409만으로 느린 재시도로 넘어가지 않는다. 중단 사유가 항상 우선한다. 화면만 닫거나 비활성화하면 그 화면의 읽기·재구독 예약을 취소하되 동일 로그인 세션의 공유 갱신은 계속해 결과를 저장하고 닫힌 화면은 재구독하지 않는다. 화면을 다시 열어도 인증·현재 미션 권한 검사를 다시 통과해야 한다. retry: 1000은 간격 참고값일 뿐이며 토큰 갱신은 동일 로그인 세션에서 공유하고 각 계정·미션의 구독 관리자는 그 결과·재접속·복구 신호를 직렬화해 연결 또는 예약 하나만 유지한다.
            로그아웃·계정 전환 전에 앱이 읽기·연결·재연결 예약·진행 중 갱신 결과·미처리 이벤트·이전 계정 커서와 캐시를 먼저 해제한다. 계정별 데이터를 분리한다. 서버가 유효 access 토큰만으로 앱의 계정 전환을 알 수는 없다. 두 인증 클라이언트의 120초 정상 만료를 다섯 차례 이상 넘긴 수신, 만료 후 공통 갱신·재구독과 앱·실기기 검증은 아직 하지 않았다.
            예: Authorization: Bearer <access-token>, Last-Event-ID: djE6MTA6Mw 헤더로 GET /api/v1/missions/10/timeline/stream 요청. 연결 후 retry: 1000과 주석을 받고 id: djE6MTA6NA, event: timeline, data: SUCCESS 항목을 처리한 뒤 id를 저장한다. 일반 페이지·빈 페이지·혼합 이력은 GET /timeline의 200 예시를 참고한다.
            """, security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "커밋된 문자·미션 이력 스트림. heartbeat는 항목이나 커서를 만들지 않는다.",
            content = @Content(mediaType = "text/event-stream", schema = @Schema(type = "string"), examples = @ExampleObject(value = "retry: 1000\n: connected\n\nid: djE6MTA6NA\nevent: timeline\ndata: {\"code\":\"SUCCESS\",\"message\":\"요청이 성공했습니다.\",\"data\":{\"id\":82,\"missionId\":10,\"sequence\":4,\"kind\":\"TEXT\",\"senderUserId\":8,\"senderRole\":\"CHILD\",\"senderNickname\":\"자녀\",\"createdAt\":\"2026-12-29T00:01:03Z\",\"text\":\"다시 해 볼게요\",\"clientMessageId\":\"phone-a-2\",\"historyId\":null,\"actionType\":null,\"imageUrl\":null}}\n\n"))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "INVALID_QUERY_PARAMETER: 잘못된 커서·헤더 충돌·URL 토큰 등 지원하지 않는 쿼리"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "구독의 AUTH_TOKEN_EXPIRED만 세션 공통 갱신 후 재구독. 갱신의 401 거절은 중단·재로그인, 새 토큰 401·UNAUTHORIZED / AUTH_TOKEN_INVALID 등 그 밖의 401도 중단. 일시 갱신 단절·서버 장애는 기존 한정 복구 절차 적용"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "MISSION_NOT_FOUND / FAMILY_NOT_FOUND: 현재 구독 자격 없음"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "CONFLICT: 프로세스 전체 상한 또는 서버 종료 중"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "시작 전 오류. 시작 뒤 오류는 연결 종료로 알린다.")
    })
    void subscribe(@Parameter(hidden = true) Long userId,
        @Parameter(description = "필수 미션 ID", required = true) Long id,
        @Parameter(hidden = true) String authorization,
        @Parameter(description = "선택 미션 커서. 생략 시 Last-Event-ID 또는 처음부터") String cursor,
        @Parameter(description = "선택 마지막 처리 이벤트의 id. cursor와 함께 주면 같아야 함") String lastEventId,
        @Parameter(hidden = true) jakarta.servlet.http.HttpServletRequest request,
        @Parameter(hidden = true) jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException;
}
