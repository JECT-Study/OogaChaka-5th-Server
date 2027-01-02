package com.ject.oogachaka.mission.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCompletionUploadRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSearchRequest;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import com.ject.oogachaka.mission.dto.MissionUpdateRequest;
import com.ject.oogachaka.mission.dto.MissionPolicyResponse;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import com.ject.oogachaka.mission.enums.MissionListView;
import com.ject.oogachaka.mission.enums.MissionStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.Explode;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.enums.ParameterStyle;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "미션", description = "가족 미션 등록·제안·부모 확정 → 자녀 인증 → 부모 완료 승인 순서. "
    + "먼저 GET /api/v1/missions/policy로 분류와 난이도 지급액을 표시한다. 로그인과 가족 생성·참여 후 Bearer access가 필요하다. "
    + "공부·독서·운동·취미·집안일·돌보기·준비물·기타 8종, LOW 하 100P·MEDIUM 중 300P·HIGH 상 500P. "
    + "신규는 난이도 또는 구버전 금액 100·300·500 중 하나 필수이며 함께 보낸 값이 충돌하면 400 INVALID_REQUEST. "
    + "기존 0점·비표준 금액과 지급 이력은 유지하고 난이도를 실제 변경할 때만 재계산한다. 기존 difficulty=null은 정상이다. "
    + "담당 부모는 부모 생성자 또는 자녀 제안을 승인한 부모다. 배정된 TODO이며 첫 인증 이력이 없을 때만 수정·삭제한다. "
    + "삭제는 기록을 보존하고 목록·상세·이력(현행 채팅 조회)·요약·요청·이미지·알림에서 제외한다. "
    + "조회·수정·삭제는 보상과 경험치를 지급하지 않는다. 반복 미션과 일반 문자 채팅은 후속 범위다.")
public interface MissionControllerDocs {

    String CONDITION_POLICY = " 인증 전 상세의 conditionVersion을 확인해 expectedConditionVersion으로 보낸다. "
        + "선택 입력이지만 현재 버전 0일 때만 생략할 수 있다. 검증된 첫 전환의 미수정 기존 TODO·반려는 0이며 기존 양수는 초기화하지 않는다. "
        + "누락 또는 불일치는 잠금 직후 사진 저장 전에 409 MISSION_CONDITIONS_CHANGED이며 상태·사진·이력·알림·보상은 바뀌지 않는다. "
        + "409 뒤 상세 재조회 → 새 제목·내용·마감·분류·난이도·금액 확인 → 받은 버전과 사진으로 다시 제출한다. "
        + "수정된 미션은 구버전의 버전 없는 요청을 거절한다. 구앱은 재조회만으로 해결되지 않으며 버전 전송 지원이 필요하다. 미변경 버전 0의 기존 요청은 유지한다.  "
        + "자녀 앱의 상세 버전 조회·전송 지원을 확인한 뒤 부모 수정·승인 난이도 변경·조건 변경 재제안을 열어야 한다. 조건을 바꾼 재제안은 같은 난이도로 승인해도 양수 버전이며 구앱의 버전 없는 인증은 409다. 단순 잠금만으로는 미리 준비한 사진의 조건을 비교할 수 없다. 조건 버전도 실제 사진 촬영 시점·내용을 증명하지 않는다. ";

    String READ_POLICY = " 삭제한 미션은 조회·요약·요청 목록에 포함하지 않고 상세·이력은 404 MISSION_NOT_FOUND다. "
        + "미션 목록·요청·상세 응답의 category는 8종이며 difficulty는 LOW/MEDIUM/HIGH 또는 과거 데이터 null이다. "
        + "rewardPoint가 저장된 약속 금액이며 기존 0점·비표준 금액을 선택지 표로 환산하지 않는다. "
        + "조회는 상태·보상·경험치를 바꾸지 않는다. 성공 200 SUCCESS, 목록이 없으면 data=[], 요약은 건수 0이다. "
        + "예: 등록 → 정책 선택 → 상세와 목록의 category/difficulty/rewardPoint 대조, 수정 후 같은 조회로 결과 확인. "
        + "401은 access 설정·갱신 후 같은 GET 재시도, 400은 날짜·상태 값을 수정 후 재시도, 404는 가족 소속과 삭제 여부를 확인한다. "
        + "기존 앱은 추가 응답 필드를 무시할 수 있으며 기존 보상은 유지된다.";

    @Operation(summary = "미션 분류·난이도 선택지",
        description = "앱의 등록·제안·수정 화면을 열기 전 호출한다. 입력은 없고 인증된 사용자 누구나 조회한다. "
            + "categories는 code와 한국어 label 8종, difficulties는 code·label·rewardPoint 3종이다. "
            + "반환 금액으로 앱이 표시하되 저장 금액은 서버가 검증한다. 기존 미션의 약속 금액을 이 표로 덮어쓰지 않는다. "
            + "성공 200 SUCCESS; 토큰 누락 401 UNAUTHORIZED, 만료는 토큰 갱신 후 같은 GET 재시도.",
        responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(name = "분류와_난이도_선택지", value = """
                {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"categories":[{"code":"STUDY","label":"공부"},{"code":"READING","label":"독서"},{"code":"EXERCISE","label":"운동"},{"code":"HOBBY","label":"취미"},{"code":"HOUSEWORK","label":"집안일"},{"code":"CARING","label":"돌보기"},{"code":"PREPARATION","label":"준비물"},{"code":"OTHER","label":"기타"}],"difficulties":[{"code":"LOW","label":"하","rewardPoint":100},{"code":"MEDIUM","label":"중","rewardPoint":300},{"code":"HIGH","label":"상","rewardPoint":500}]}}
                """))),
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    ApiResponse<MissionPolicyResponse> getMissionPolicy();

    @Operation(summary = "담당 부모의 첫 인증 전 미션 수정",
        description = """
            목적: 부모가 배정 완료한 TODO의 제목·내용·마감일·분류·난이도를 부분 수정한다.
            순서: 정책 조회 → 부모 등록 또는 자녀 제안 승인 → 상세 조회 → PATCH /api/v1/missions/{id} → 상세/목록 재조회.
            같은 가족 PARENT이고 assignedParentId가 본인인 부모만 허용한다. 담당 부모가 없는 제안·등록 반려는 403이며 승인/재제안 절차로 처리한다.
            첫 인증 뒤 인증 대기·반려 후 재도전·완료는 수정할 수 없다. 첫 인증 이력과 상태를 미션 잠금 안에서 재확인한다.
            모든 필드는 선택이며 생략/null은 유지, 빈 객체는 변경 없음. content=""는 내용 비우기, 공백 제목·잘못된 enum은 400.
            category는 8종, difficulty는 LOW/MEDIUM/HIGH. difficulty 생략/null/동일 값이면 기존 약속 금액을 유지한다.
            실제 난이도 변경 때만 100/300/500으로 재계산한다. rewardPoint는 변경 결과와 같을 때만 허용하며 금액 단독 변경은 불가하다.
            endDate는 기존 시작일 이상이어야 한다. 마감 뒤 제출 가능 여부와 경험치 규칙은 종전 그대로다.
            예: {"title":"책 두 권 읽기","category":"READING","difficulty":"MEDIUM"} → TODO, rewardPoint=300.
            예: 기존 0점 미션에서 {"title":"새 제목"} → rewardPoint=0, difficulty=null 유지.
            인증과 경합해 인증이 먼저 커밋되면 409 MISSION_INVALID_STATUS. 수정을 먼저 마치면 옛 조건 버전 인증은 409로 거절하고 자녀가 새 조건을 재조회·확인해야 한다.
            성공 200 SUCCESS와 수정된 미션. 부모 외/다른 담당 부모 403 FORBIDDEN, 다른 가족·삭제·없는 ID 404 MISSION_NOT_FOUND.
            400 INVALID_REQUEST는 입력 수정 후 재시도, 400 INVALID_SCHEDULE_TIME은 마감일 수정 후 재시도한다.
            409는 상세 재조회 후 인증 절차를 이어가며 같은 PATCH를 반복하지 않는다. 성공 응답 유실 시 GET으로 결과 확인 후 필요할 때만 재시도한다.
            구버전 앱은 추가 필드를 무시해도 조회할 수 있으나 신규 임의 금액 등록은 거절되므로 앱 전환과 배포 시점 조율이 필요하다.
            """,
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true,
                content = @Content(examples = @ExampleObject(name = "난이도_수정_성공", value = """
                    {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"missionId":10,"title":"책 두 권 읽기","rewardPoint":300,"status":"TODO","startDate":"2026-12-29","endDate":"2026-12-31","category":"READING","difficulty":"MEDIUM","assignedParentId":7}}
                    """))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "잘못된 입력/금액 충돌 또는 기간 오류"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "인증 누락·만료. 갱신 후 재시도"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "같은 가족의 담당 부모만 변경 가능"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "삭제·부재·다른 가족 미션"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "담당 부모의 요청이지만 허용되지 않는 상태 또는 첫 인증 이력 존재",
                content = @Content(examples = @ExampleObject(value = "{\"code\":\"MISSION_INVALID_STATUS\",\"message\":\"현재 미션 상태에서는 할 수 없는 요청입니다.\",\"data\":null}")))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    ApiResponse<MissionResponse> updateMission(@Parameter(hidden = true) Long userId, Long id, MissionUpdateRequest request);

    @Operation(summary = "담당 부모의 첫 인증 전 미션 삭제",
        description = "상세 조회 후 같은 가족의 담당 부모가 배정된 TODO에 호출한다. 본문 없음. 첫 인증 이력이 있으면 409로 거절한다. "
            + "수정·삭제·인증·승인은 같은 미션 잠금을 공유한다. 삭제가 먼저면 후속 인증은 404이고 사진·이력·보상을 새로 남기지 않는다. "
            + "인증이 먼저면 삭제가 409이며 기존 사진·이력·금액·보상은 유지된다. 삭제는 물리 행·요청 이력·지급 이력을 지우지 않는다. "
            + "성공 200 {code:SUCCESS,message:요청이 성공했습니다.,data:null}. 삭제 후 목록·요약·요청·상세·이력·이미지·마감 및 지연 알림 판단에서 제외한다. "
            + "알림은 전송 직전에 짧게 조회하고 DB 연결을 반환한 뒤 외부로 보낸다. 판단이 끝난 뒤 삭제하면 이미 결정된 한 건이 전송될 수 있다. "
            + "예: DELETE /api/v1/missions/10 → 200, GET /api/v1/missions/10 → 404 MISSION_NOT_FOUND. "
            + "자녀·다른 담당 부모 403 FORBIDDEN, 다른 가족·없는 ID·이미 삭제 404 MISSION_NOT_FOUND. "
            + "성공 응답 유실 뒤 재삭제는 404이며 GET 404로 완료 여부를 확인한다. 409는 상세 재조회 후 기존 인증 절차를 이어간다. "
            + "토큰 누락·만료는 401, 토큰 갱신 후 재시도. 구버전 조회도 삭제 항목을 반환하지 않는다.",
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true,
                content = @Content(examples = @ExampleObject(name = "삭제_성공", value = """
                    {"code":"SUCCESS","message":"요청이 성공했습니다.","data":null}
                    """))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "인증 필요"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "담당 부모 아님"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "삭제·부재·다른 가족"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "담당 부모의 요청이지만 허용되지 않는 상태 또는 첫 인증 이력 존재")},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    ApiResponse<Void> deleteMission(@Parameter(hidden = true) Long userId, Long id);

    @Operation(summary = "미션 생성 또는 등록 요청",
        description = "부모가 assignedChildId의 자녀에게 TODO로 만들고, 자녀가 요청하면 자기 자신을 담당으로 PROPOSED로 등록한다. "
            + "시작일은 요청한 날(한국 날짜)이며 자녀의 요청은 승인한 날로 다시 정한다. "
            + "title·endDate 필수, content 선택 기본 null, category 선택 기본 OTHER, 부모 assignedChildId 필수. "
            + "difficulty 또는 rewardPoint 중 하나 필수. 예: {title:책 읽기,endDate:2026-12-31,difficulty:LOW,category:READING,assignedChildId:42}. "
            + "LOW=100·MEDIUM=300·HIGH=500을 서버가 저장한다. 난이도 없는 구버전 금액은 세 값만 허용하고 충돌은 400 INVALID_REQUEST. "
            + "성공은 201 CREATED와 TODO 또는 PROPOSED이며 생성 시 보상·경험치는 지급하지 않는다. 응답 유실은 목록 확인 후 재등록한다(생성은 멱등하지 않음). "
            + "부모가 assignedChildId를 빠뜨리거나 같은 가족의 자녀가 아니면 400 INVALID_REQUEST, "
            + "종료일이 오늘보다 이르면 400 INVALID_SCHEDULE_TIME, 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", useReturnTypeSchema = true),
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> createMission(Long userId, MissionCreateRequest request);

    @Operation(summary = "등록 요청 승인·반려",
        description = "같은 가족의 부모가 PROPOSED를 승인하면 TODO가 되고 시작일이 승인한 날로 정해진다. 사유를 남겨 반려하면 PROPOSAL_REJECTED가 된다. "
            + "approved 필수, 반려 message 필수. 승인 시 difficulty 선택으로 부모가 난이도를 확정하며 생략/동일 값은 원액 유지, 실제 변경만 재계산한다. "
            + "승인한 부모가 담당 부모가 된다. 예: {approved:true,difficulty:HIGH} → TODO 500P. 반려에 difficulty를 보내면 400. "
            + "기존 미결 제안의 0점·비표준 금액도 난이도를 바꾸기 전까지 유지한다. 성공 200; 중복 승인은 409, 상세 재조회 후 상태 확인한다. "
            + "난이도를 실제로 바꾸면 conditionVersion이 증가하고 동일 난이도 승인은 기존 버전을 유지한다. 조건 변경 재제안의 양수 버전도 초기화하지 않는다. "
            + "인증할 자녀는 상세의 최신 conditionVersion을 확인해 두 인증 경로에 expectedConditionVersion으로 전송한다. 구앱은 재조회만으로 해결되지 않는다. "
            + "앱 지원 확인 전 난이도 변경 승인·조건 변경 재제안의 개방은 외부 전환 절차로 제한해야 한다. 이 API가 앱 지원 여부를 자동 판별하거나 기능을 차단하는 것은 아니다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST, "
            + "종료일이 이미 지난 요청을 승인하면 400 INVALID_SCHEDULE_TIME이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> decideRegistration(Long userId, Long id, MissionDecisionRequest request);

    @Operation(summary = "등록 재요청",
        description = "요청한 자녀가 내용을 고쳐 PROPOSAL_REJECTED를 PROPOSED로 되돌리고, 시작일은 재요청한 날로 다시 정한다. assignedChildId는 쓰지 않는다. "
            + "title·endDate 필수, content 선택 기본 null. category·difficulty 생략/null은 기존 유지, 실제 난이도 변경 시에만 재계산한다. "
            + "기존 rewardPoint를 그대로 보내거나 생략하면 0점·비표준 금액도 유지한다. 변경 결과와 금액 충돌은 400 INVALID_REQUEST. "
            + "예: {title:다시 읽기,endDate:2026-12-31,difficulty:MEDIUM} → PROPOSED 300P. 성공 200 후 부모 승인 절차가 다시 필요하다. "
            + "성공 응답 유실은 상세로 PROPOSED인지 확인하고 중복 요청 409는 반복하지 않는다. "
            + "제목·내용·마감·분류·난이도가 실제 바뀌면 conditionVersion이 증가하고 동일 조건은 유지한다. 이후 같은 난이도 승인도 양수를 보존한다. "
            + "양수 미션의 버전 없는 인증은 409다. 상세 최신 conditionVersion 확인 후 JSON·multipart 인증의 expectedConditionVersion으로 전송해야 하며 구앱의 재조회만으로 해결되지 않는다. "
            + "이 API에는 앱 지원 여부를 판별하는 전환 차단 설정이 없으므로 지원 확인 전에는 조건 변경 재제안도 외부에서 제한해야 한다. "
            + "담당 자녀가 아니면 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, "
            + "종료일이 오늘보다 이르면 400 INVALID_SCHEDULE_TIME이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> resubmitRegistration(Long userId, Long id, MissionCreateRequest request);

    @Operation(summary = "완료 인증 요청·재도전",
        description = "담당 자녀가 사진으로 인증하면 TODO 또는 REJECTED가 VERIFICATION_REQUESTED로 바뀐다. "
            + "마감 후 제출도 종전처럼 가능하다. 첫 인증 시각·사진·요청 이력을 보존하며 이후 부모 수정·삭제는 409다. "
            + "담당 자녀가 아니면 403 FORBIDDEN, 삭제/다른 가족/없는 미션은 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS다. "
            + "응답 유실 시 상세의 최근 인증을 확인하며 중복 제출 409를 무조건 재시도하지 않는다." + CONDITION_POLICY,
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "조건 변경은 재조회·확인 후 재제출; 상태 충돌은 최근 인증 재조회",
                content = @Content(examples = @ExampleObject(name = "미션_조건_재확인", value = "{\"code\":\"MISSION_CONDITIONS_CHANGED\",\"message\":\"미션 조건을 다시 조회하고 확인한 뒤 인증해 주세요.\",\"data\":null}")))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> requestCompletion(Long userId, Long id, MissionCompletionRequest request);

    @Operation(summary = "사진 파일로 완료 인증 요청·재도전",
        description = "multipart/form-data의 request(application/json: message 선택)와 file(필수 PNG/JPEG, 1~5242880바이트)을 보낸다. "
            + "같은 가족의 담당 자녀만 TODO·REJECTED에서 요청할 수 있다. 상태·이력·이미지는 함께 커밋/롤백되며 보상은 부모 승인 때만 지급한다. "
            + "예: 상세 conditionVersion=1 확인 후 request={message:완료했어요,expectedConditionVersion:1}와 file=proof.png → 200 VERIFICATION_REQUESTED와 보호 이미지 URL. "
            + "마감 뒤 인증도 기존처럼 허용한다. 삭제가 먼저면 404로 사진을 저장하지 않으며 인증이 먼저면 부모 수정·삭제는 409다. "
            + "잘못된 사진은 400 INVALID_REQUEST, 크기 초과 413 IMAGE_TOO_LARGE, 형식 415 UNSUPPORTED_MEDIA_TYPE으로 원상태를 유지한다. "
            + "사진을 수정 후 재요청하고 응답 유실은 상세의 최근 인증을 확인한다. 409 중복 인증은 반복하지 않는다." + CONDITION_POLICY,
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "조건 변경은 재조회·확인 후 재제출; 상태 충돌은 최근 인증 재조회",
                content = @Content(examples = @ExampleObject(name = "미션_조건_재확인", value = "{\"code\":\"MISSION_CONDITIONS_CHANGED\",\"message\":\"미션 조건을 다시 조회하고 확인한 뒤 인증해 주세요.\",\"data\":null}")))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> uploadCompletionImage(@Parameter(hidden = true) Long userId, Long id,
        MissionCompletionUploadRequest request, MultipartFile file);

    @Operation(summary = "완료 인증 승인·반려",
        description = "같은 가족의 부모가 VERIFICATION_REQUESTED를 처음 승인하면 COMPLETED가 되고 담당 자녀에게 포인트·적립 이력과 설정된 경험치를 한 번 지급한다. "
            + "0점은 포인트 이력 없이 경험치만 지급한다. 캐릭터 누락은 404 CHARACTER_NOT_FOUND이며 상태·이력·보상은 모두 롤백된다. 반려하면 REJECTED가 된다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true,
        description = "저장된 약속 금액을 사용하며 선택지 표로 재계산하지 않는다. difficulty 입력은 허용하지 않는다. "
            + "예: {approved:true} → COMPLETED와 저장 보상 한 번 지급; 같은 승인을 다시 보내면 409다. "
            + "응답 유실은 상세의 COMPLETED와 포인트 내역을 확인하고, 409를 무조건 반복하지 않는다. "
            + "롤백된 실패는 원인을 해결한 뒤 같은 승인으로 재시도한다.")
    ApiResponse<MissionResponse> decideCompletion(Long userId, Long id, MissionDecisionRequest request);

    @Operation(summary = "미션 요약",
        description = """
            ### 목적과 호출 순서
            같은 가족의 미션을 조건별로 집계한다. 로그인과 가족 생성·참여를 마친 후 Authorize에 access 토큰을 넣는다.
            `GET /api/v1/missions`로 목록을 조회하고 같은 범위와 필터로 이 API를 호출해 건수를 비교한다. 요약만 단독 호출해도 된다.
            부모·담당 자녀·같은 가족의 다른 자녀가 같은 가족 범위를 조회한다. 사용자·자녀·가족 ID를 입력받지 않으며 다른 가족의 미션은 포함하지 않는다.

            ### 선택 입력과 기본값
            필수 쿼리 입력은 없다. `date` 생략 또는 `date=`는 전 기간, 지정하면 시작일 ≤ date ≤ 종료일이다.
            `statuses` 생략 또는 빈 목록은 TODO·VERIFICATION_REQUESTED·REJECTED·COMPLETED를 집계한다. PROPOSED와 PROPOSAL_REJECTED는 기본 제외한다.
            `statuses=TODO&statuses=REJECTED`처럼 대문자 저장 상태를 반복하면 그 상태들의 합집합으로 기본값을 대체한다.
            `view` 생략 또는 `view=`는 화면 분류를 적용하지 않는다. ALL·IN_PROGRESS·ENDED를 명시하면 배정 미션만 분류하며 두 제안 상태를 항상 제외한다.
            단일 빈 입력 `statuses=`는 빈 목록으로 처리되어 기본 상태를 사용한다. 공백이나 잘못된 값을 보내는 대신 사용하지 않는 조건은 제거한다.
            date·statuses·view는 서로 교집합이다. 예를 들어 `statuses=COMPLETED&view=IN_PROGRESS`의 total은 0이다.

            ### 목록과 건수를 비교하는 방법
            기본 목록은 PROPOSED를 포함하고 기본 요약은 제외하므로 건수가 다를 수 있다.
            같은 가족·날짜 범위에서 동일한 view 또는 동일한 비어 있지 않은 statuses를 명시하고, 나머지 조건도 모두 같게 보낸다.
            예: `/api/v1/missions?view=ENDED`와 `/api/v1/missions/summary?view=ENDED`.
            total은 조건에 맞는 건수, completed는 그중 저장 상태가 COMPLETED인 건수, incomplete는 total-completed다.
            incomplete는 진행 중 건수가 아니며 마감된 미인증·재도전도 포함한다. 결과가 없으면 세 값 모두 0이다.

            ### 분류와 조회의 영향
            분류 기준은 조회 date가 아닌 서버의 한국 오늘 날짜(Asia/Seoul)다. TODO·REJECTED는 마감 당일까지 진행 중이고 다음 날 00:00부터 종료다.
            COMPLETED는 마감 전후 모두 종료, VERIFICATION_REQUESTED는 마감 후에도 진행 중이다. 마감 후 승인 대기를 반려하면 REJECTED이므로 종료에 집계된다.
            시작일 또는 종료일이 NULL인 불완전 기간은 모든 조건에서 제외한다. 조회는 미션 상태·인증 이력·포인트·보상을 변경하지 않는다.
            일반 등록의 시작일은 생성·승인한 날이다. 예외적으로 미래 시작일 데이터가 있으면 날짜 없는 조회에 포함하고 현재 분류는 시작일로 제한하지 않는다.
            미래 미션 전용 대기 정책은 미확정이며 이번 조회에서 제출·보상 정책을 변경하지 않는다.

            ### 따라 하는 예시와 기존 앱
            설명용으로 한국 날짜가 2026-12-19이고 해당 가족의 조회 대상이 101번(TODO, 2026-12-17~2026-12-18, 미인증) 한 건이라고 가정한다.
            `GET /api/v1/missions/summary?view=ENDED`는 total=1, completed=0, incomplete=1이다. IN_PROGRESS는 모두 0이다.
            `?date=2026-12-18&statuses=TODO&view=ENDED`도 1건이며, `?date=2026-12-19&view=ALL`은 기간 밖이므로 0건이다.
            실제 데이터와 한국 오늘 날짜에 따라 결과는 달라진다. 101은 정상 미인증 마감 사례를 설명하는 합성 ID다.
            종전 앱의 date 지정 요약은 그대로 사용할 수 있다. 전체·진행 중·종료의 날짜 없는 조회와 새 view는 앱의 별도 연동이 필요하다.
            오늘 목록과 인증 요청 목록의 조합은 인증 이력이 없는 지난 TODO를 놓치므로 전 기간 집계의 대체 수단이 아니다.
            """ + READ_POLICY,
        parameters = {
            @Parameter(name = "date", in = ParameterIn.QUERY, required = false, allowEmptyValue = true,
                description = "선택 날짜 yyyy-MM-dd. 생략·빈 값은 전 기간, 지정하면 미션 기간 양 끝 포함. 화면 분류의 오늘 날짜를 바꾸지 않는다.",
                schema = @Schema(type = "string", format = "date"), example = "2026-12-18"),
            @Parameter(name = "statuses", in = ParameterIn.QUERY, required = false, allowEmptyValue = true,
                description = "선택 저장 상태 목록. 반복 파라미터로 전달한다. 생략·빈 목록·단일 statuses=는 TODO·VERIFICATION_REQUESTED·REJECTED·COMPLETED. "
                    + "명시하면 기본값 대체. PROPOSED 또는 PROPOSAL_REJECTED도 명시 조회 가능하지만 view와 함께 보내면 두 제안은 제외한다.",
                style = ParameterStyle.FORM, explode = Explode.TRUE,
                array = @ArraySchema(schema = @Schema(implementation = MissionStatus.class)),
                examples = @ExampleObject(name = "미인증과_재도전", value = "[\"TODO\",\"REJECTED\"]"))},
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조건별 집계. data는 total·completed·incomplete 정수 객체다.",
                useReturnTypeSchema = true, content = @Content(examples = {
                    @ExampleObject(name = "마감된_미인증_101_한_건", summary = "설명용 데이터에서 view=ENDED",
                        value = """
                            {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"total":1,"completed":0,"incomplete":1}}
                            """),
                    @ExampleObject(name = "일치하는_미션_없음", summary = "설명용 데이터에서 view=IN_PROGRESS",
                        value = """
                            {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"total":0,"completed":0,"incomplete":0}}
                            """)})),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                description = "INVALID_REQUEST: 실제 존재하는 yyyy-MM-dd 날짜와 허용된 대문자 statuses·view인지 확인한다. 예: 2026-02-30, statuses=DONE, view=DONE은 오류다. 조건을 수정하거나 제거한 뒤 재조회한다.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(name = "잘못된_조회_조건", value = """
                        {"code":"INVALID_REQUEST","message":"올바르지 않은 요청입니다.","data":null}
                        """))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                description = "토큰 누락은 Authorize를 설정한다. 만료는 유효한 refresh로 POST /api/v1/auth/refresh 후 새 access를 설정하고 같은 GET을 재시도한다. 갱신 실패·잘못된 토큰은 다시 로그인한다. refresh 토큰을 Bearer access로 보내지 않는다.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class), examples = {
                    @ExampleObject(name = "토큰_누락", value = """
                        {"code":"UNAUTHORIZED","message":"인증이 필요합니다.","data":null}
                        """),
                    @ExampleObject(name = "access_만료", value = """
                        {"code":"AUTH_TOKEN_EXPIRED","message":"인증 토큰이 만료되었습니다.","data":null}
                        """),
                    @ExampleObject(name = "토큰_형식이나_종류_오류", value = """
                        {"code":"AUTH_TOKEN_INVALID","message":"유효하지 않은 인증 토큰입니다.","data":null}
                        """)})),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
                description = "FAMILY_NOT_FOUND: 로그인 사용자의 가족 소속이 없다. 가족 생성 또는 초대 참여를 마친 후 재조회한다. 다른 가족의 ID를 지정해서 해결하는 API가 아니다.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(name = "가족_미가입", value = """
                        {"code":"FAMILY_NOT_FOUND","message":"속한 가족이 없습니다.","data":null}
                        """)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    // 예시와 함께 실제 제네릭 반환형의 응답 스키마도 생성한다.
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    ApiResponse<MissionSummaryResponse> getMissionSummary(@Parameter(hidden = true) Long userId,
        @ParameterObject MissionSearchRequest request,
        @Parameter(name = "view", in = ParameterIn.QUERY, required = false, allowEmptyValue = true,
            description = "선택 화면 분류. 생략·빈 값은 분류 없음이며 ALL을 기본 적용하지 않는다. ALL=배정 전체, IN_PROGRESS=진행 중, ENDED=종료. "
                + "저장 상태를 바꾸지 않고 date·statuses와 교집합 적용하며, 두 제안 상태는 모든 view에서 제외한다.",
            schema = @Schema(implementation = MissionListView.class), example = "ENDED") MissionListView view);

    @Operation(summary = "미션 목록",
        description = """
            ### 목적과 호출 순서
            가족 미션의 전 기간·진행 중·종료 목록을 조회한다. 로그인과 가족 생성·참여를 마친 후 Authorize에 access 토큰을 넣는다.
            1. `GET /api/v1/missions?view=ALL`로 배정된 미션 전체를 조회한다.
            2. 진행 중은 view=IN_PROGRESS, 종료는 view=ENDED로 바꿔 조회한다. 사용하지 않는 필터는 쿼리에서 제거한다.
            3. 건수는 `GET /api/v1/missions/summary`에 같은 범위와 조건을 보내 비교한다. 추가 선행 조회는 필수가 아니다.
            부모·담당 자녀·같은 가족의 다른 자녀가 같은 가족 범위를 조회한다. 사용자·자녀·가족 ID를 입력받지 않으며 다른 가족의 미션은 포함하지 않는다.

            ### 선택 입력과 기본값
            필수 쿼리 입력은 없다. `date` 생략 또는 `date=`는 전 기간, 지정하면 시작일 ≤ date ≤ 종료일이다.
            `statuses` 생략 또는 빈 목록은 PROPOSED·TODO·VERIFICATION_REQUESTED·REJECTED·COMPLETED를 조회한다. PROPOSAL_REJECTED만 기본 제외한다.
            `statuses=TODO&statuses=REJECTED`처럼 대문자 저장 상태를 반복하면 그 상태들의 합집합으로 기본값을 대체한다.
            `statuses=PROPOSAL_REJECTED`로 정상 기간의 등록 반려도 명시 조회할 수 있다.
            `view` 생략 또는 `view=`는 화면 분류를 적용하지 않는다. ALL·IN_PROGRESS·ENDED를 명시하면 배정 미션만 분류하며 두 제안 상태를 항상 제외한다.
            단일 빈 입력 `statuses=`는 빈 목록으로 처리되어 기본 상태를 사용한다. 공백이나 잘못된 값을 보내는 대신 사용하지 않는 조건은 제거한다.
            date·statuses·view는 서로 교집합이다. `statuses=COMPLETED&view=IN_PROGRESS` 또는 `statuses=PROPOSED&view=ALL`은 빈 배열이다.
            기본 목록은 PROPOSED를 포함하고 기본 요약은 두 제안을 제외하므로 건수가 다를 수 있다.
            같은 가족·날짜 범위에서 동일한 view 또는 동일한 비어 있지 않은 statuses를 명시하고 나머지 조건도 모두 같게 보내 비교한다.

            ### 저장 상태와 화면 분류
            응답 status는 저장된 PROPOSED·PROPOSAL_REJECTED·TODO·VERIFICATION_REQUESTED·REJECTED·COMPLETED 중 하나이며 화면 분류로 바꾸지 않는다.
            분류 기준은 조회 date가 아닌 서버의 한국 오늘 날짜(Asia/Seoul)다. TODO·REJECTED는 마감 당일까지 진행 중이고 다음 날 00:00부터 종료다.
            따라서 미인증 TODO·재도전 REJECTED가 마감되면 저장 상태를 유지한 채 ENDED 목록에 포함된다.
            COMPLETED는 마감 전후 모두 종료, VERIFICATION_REQUESTED는 마감 후에도 진행 중이다. 마감 후 승인 대기를 반려하면 REJECTED이므로 종료에 포함된다.
            시작일 또는 종료일이 NULL인 불완전 기간은 모든 조건에서 제외한다. 인증·완료 이력이 여러 개여도 미션마다 한 번만 나온다.
            미션 ID 오름차순이며 페이지네이션은 없다. 결과가 없으면 data는 빈 배열이다.
            조회는 미션 상태·인증 이력·포인트·보상을 변경하지 않는다.
            일반 등록의 시작일은 생성·승인한 날이다. 예외적으로 미래 시작일 데이터가 있으면 날짜 없는 전체에 포함하며 현재 분류는 시작일로 제한하지 않는다.
            미래 미션 전용 대기 정책은 미확정이며 이번 조회에서 제출·보상 정책을 변경하지 않는다.

            ### 따라 하는 예시와 기존 앱
            설명용으로 한국 날짜가 2026-12-19이고 해당 가족의 조회 대상이 101번(TODO, 2026-12-17~2026-12-18, 미인증) 한 건이라고 가정한다.
            `GET /api/v1/missions?view=ALL`과 `?view=ENDED`는 101을 한 번 반환하며 status는 TODO다. `?view=IN_PROGRESS`는 빈 배열이다.
            `?date=2026-12-18&statuses=TODO&view=ENDED`도 101을 반환하고, `?date=2026-12-19&view=ALL`은 기간 밖이므로 빈 배열이다.
            실제 데이터와 한국 오늘 날짜에 따라 결과는 달라진다. 101은 정상 미인증 마감 사례를 설명하는 합성 ID다.
            종전 앱의 `?date=오늘&statuses=...` 호출은 그 날짜 범위로 유지된다.
            오늘 TODO와 `/completion-requests`·`/registration-requests`를 합쳐도 인증·제안 이력이 없는 지난 TODO 101은 빠질 수 있다.
            날짜 없는 전 기간 조회와 새 view는 서버에서 제공하며 기존 앱의 별도 연동이 필요하다. 필터 전환 시 이전 목록이 보이는 앱 동작은 이 API에서 변경하지 않는다.
            """ + READ_POLICY,
        parameters = {
            @Parameter(name = "date", in = ParameterIn.QUERY, required = false, allowEmptyValue = true,
                description = "선택 날짜 yyyy-MM-dd. 생략·빈 값은 전 기간, 지정하면 미션 기간 양 끝 포함. 화면 분류의 오늘 날짜를 바꾸지 않는다.",
                schema = @Schema(type = "string", format = "date"), example = "2026-12-18"),
            @Parameter(name = "statuses", in = ParameterIn.QUERY, required = false, allowEmptyValue = true,
                description = "선택 저장 상태 목록. 반복 파라미터로 전달한다. 생략·빈 목록·단일 statuses=는 PROPOSED·TODO·VERIFICATION_REQUESTED·REJECTED·COMPLETED. "
                    + "명시하면 기본값 대체. PROPOSAL_REJECTED도 명시 조회 가능하지만 view와 함께 보내면 두 제안은 제외한다.",
                style = ParameterStyle.FORM, explode = Explode.TRUE,
                array = @ArraySchema(schema = @Schema(implementation = MissionStatus.class)),
                examples = @ExampleObject(name = "미인증과_재도전", value = "[\"TODO\",\"REJECTED\"]"))},
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조건에 맞는 미션 배열. 각 항목은 저장 상태와 시작일·종료일을 반환한다.",
                useReturnTypeSchema = true, content = @Content(examples = {
                    @ExampleObject(name = "마감된_미인증_101_한_건", summary = "설명용 데이터에서 view=ENDED 또는 ALL",
                        value = """
                            {"code":"SUCCESS","message":"요청이 성공했습니다.","data":[{"missionId":101,"title":"책 읽기","rewardPoint":0,"status":"TODO","startDate":"2026-12-17","endDate":"2026-12-18"}]}
                            """),
                    @ExampleObject(name = "일치하는_미션_없음", summary = "설명용 데이터에서 view=IN_PROGRESS",
                        value = """
                            {"code":"SUCCESS","message":"요청이 성공했습니다.","data":[]}
                            """)})),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                description = "INVALID_REQUEST: 실제 존재하는 yyyy-MM-dd 날짜와 허용된 대문자 statuses·view인지 확인한다. 예: 2026-02-30, statuses=DONE, view=DONE은 오류다. 조건을 수정하거나 제거한 뒤 재조회한다.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(name = "잘못된_조회_조건", value = """
                        {"code":"INVALID_REQUEST","message":"올바르지 않은 요청입니다.","data":null}
                        """))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                description = "토큰 누락은 Authorize를 설정한다. 만료는 유효한 refresh로 POST /api/v1/auth/refresh 후 새 access를 설정하고 같은 GET을 재시도한다. 갱신 실패·잘못된 토큰은 다시 로그인한다. refresh 토큰을 Bearer access로 보내지 않는다.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class), examples = {
                    @ExampleObject(name = "토큰_누락", value = """
                        {"code":"UNAUTHORIZED","message":"인증이 필요합니다.","data":null}
                        """),
                    @ExampleObject(name = "access_만료", value = """
                        {"code":"AUTH_TOKEN_EXPIRED","message":"인증 토큰이 만료되었습니다.","data":null}
                        """),
                    @ExampleObject(name = "토큰_형식이나_종류_오류", value = """
                        {"code":"AUTH_TOKEN_INVALID","message":"유효하지 않은 인증 토큰입니다.","data":null}
                        """)})),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
                description = "FAMILY_NOT_FOUND: 로그인 사용자의 가족 소속이 없다. 가족 생성 또는 초대 참여를 마친 후 재조회한다. 다른 가족의 ID를 지정해서 해결하는 API가 아니다.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(name = "가족_미가입", value = """
                        {"code":"FAMILY_NOT_FOUND","message":"속한 가족이 없습니다.","data":null}
                        """)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    // 예시와 함께 실제 제네릭 반환형의 응답 스키마도 생성한다.
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    ApiResponse<List<MissionResponse>> listMissions(@Parameter(hidden = true) Long userId, @ParameterObject MissionSearchRequest request,
        @Parameter(name = "view", in = ParameterIn.QUERY, required = false, allowEmptyValue = true,
            description = "선택 화면 분류. 생략·빈 값은 분류 없음이며 ALL을 기본 적용하지 않는다. ALL=배정 전체, IN_PROGRESS=진행 중, ENDED=종료. "
                + "저장 상태를 바꾸지 않고 date·statuses와 교집합 적용하며, 두 제안 상태는 모든 view에서 제외한다.",
            schema = @Schema(implementation = MissionListView.class), example = "ENDED") MissionListView view);

    @Operation(summary = "등록 요청 목록",
        description = "자녀가 등록을 요청한 미션을 처리된 것까지 마지막 요청이 최근인 순서로 조회한다. "
            + "date와 statuses는 보낸 것만 적용한다. date만 보내도 처리된 것을 포함한 모든 상태를 조회한다. "
            + "예) 날짜별 대기 요청은 date와 statuses=PROPOSED, 반려는 statuses=PROPOSAL_REJECTED. "
            + "날짜나 상태 형식 오류는 400 INVALID_REQUEST, 속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다." + READ_POLICY,
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "날짜나 상태 형식 오류: INVALID_REQUEST",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listRegistrationRequests(Long userId, @ParameterObject MissionSearchRequest request);

    @Operation(summary = "완료 인증 목록",
        description = "자녀가 완료 인증을 보낸 미션을 처리된 것까지 마지막 인증이 최근인 순서로 조회한다. "
            + "date와 statuses는 보낸 것만 적용한다. 예) 대기 statuses=VERIFICATION_REQUESTED, 완료 statuses=COMPLETED, "
            + "반려되어 다시 제출할 수 있는 상태 statuses=REJECTED. "
            + "날짜나 상태 형식 오류는 400 INVALID_REQUEST, 속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다." + READ_POLICY,
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "날짜나 상태 형식 오류: INVALID_REQUEST",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listCompletionRequests(Long userId, @ParameterObject MissionSearchRequest request);

    @Operation(summary = "미션 상세",
        description = "가족 구성원이 생성자·담당 자녀, 가장 최근 인증과 반려 사유를 조회한다. "
            + "미션이 없거나 다른 가족의 미션이면 404 MISSION_NOT_FOUND를 반환한다." + READ_POLICY,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionDetailResponse> getMission(Long userId, Long id);

    @Operation(summary = "미션 이력",
        description = "가족 구성원이 미션의 행동 이력을 ID 오름차순으로 조회한다. "
            + "미션이 없거나 다른 가족의 미션이면 404 MISSION_NOT_FOUND를 반환한다." + READ_POLICY,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionHistoryResponse>> listMissionHistories(Long userId, Long id);
}
