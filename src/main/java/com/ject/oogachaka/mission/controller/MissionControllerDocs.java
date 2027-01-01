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
import com.ject.oogachaka.mission.enums.MissionListView;
import com.ject.oogachaka.mission.enums.MissionStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.Explode;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.enums.ParameterStyle;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "미션", description = "가족 미션 등록, 완료 인증 및 조회")
public interface MissionControllerDocs {

    @Operation(summary = "미션 생성 또는 등록 요청",
        description = "부모가 assignedChildId의 자녀에게 TODO로 만들고, 자녀가 요청하면 자기 자신을 담당으로 PROPOSED로 등록한다. "
            + "시작일은 요청한 날(한국 날짜)이며 자녀의 요청은 승인한 날로 다시 정한다. "
            + "부모가 assignedChildId를 빠뜨리거나 같은 가족의 자녀가 아니면 400 INVALID_REQUEST, "
            + "종료일이 오늘보다 이르면 400 INVALID_SCHEDULE_TIME, 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", useReturnTypeSchema = true),
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> createMission(Long userId, MissionCreateRequest request);

    @Operation(summary = "등록 요청 승인·반려",
        description = "같은 가족의 부모가 PROPOSED를 승인하면 TODO가 되고 시작일이 승인한 날로 정해진다. 사유를 남겨 반려하면 PROPOSAL_REJECTED가 된다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST, "
            + "종료일이 이미 지난 요청을 승인하면 400 INVALID_SCHEDULE_TIME이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> decideRegistration(Long userId, Long id, MissionDecisionRequest request);

    @Operation(summary = "등록 재요청",
        description = "요청한 자녀가 내용을 고쳐 PROPOSAL_REJECTED를 PROPOSED로 되돌리고, 시작일은 재요청한 날로 다시 정한다. assignedChildId는 쓰지 않는다. "
            + "담당 자녀가 아니면 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, "
            + "종료일이 오늘보다 이르면 400 INVALID_SCHEDULE_TIME이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> resubmitRegistration(Long userId, Long id, MissionCreateRequest request);

    @Operation(summary = "완료 인증 요청·재도전",
        description = "담당 자녀가 사진으로 인증하면 TODO 또는 REJECTED가 VERIFICATION_REQUESTED로 바뀐다. "
            + "담당 자녀가 아니면 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> requestCompletion(Long userId, Long id, MissionCompletionRequest request);

    @Operation(summary = "사진 파일로 완료 인증 요청·재도전",
        description = "multipart/form-data의 request(application/json: message 선택)와 file(필수 PNG/JPEG, 1~5242880바이트)을 보낸다. "
            + "같은 가족의 담당 자녀만 TODO·REJECTED에서 요청할 수 있다. 상태·이력·이미지는 함께 커밋/롤백되며 보상은 부모 승인 때만 지급한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> uploadCompletionImage(@Parameter(hidden = true) Long userId, Long id,
        MissionCompletionUploadRequest request, MultipartFile file);

    @Operation(summary = "완료 인증 승인·반려",
        description = "같은 가족의 부모가 VERIFICATION_REQUESTED를 처음 승인하면 COMPLETED가 되고 담당 자녀에게 포인트·적립 이력과 설정된 경험치를 한 번 지급한다. "
            + "0점은 포인트 이력 없이 경험치만 지급한다. 캐릭터 누락은 404 CHARACTER_NOT_FOUND이며 상태·이력·보상은 모두 롤백된다. 반려하면 REJECTED가 된다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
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
            """,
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
            """,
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
            + "날짜나 상태 형식 오류는 400 INVALID_REQUEST, 속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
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
            + "날짜나 상태 형식 오류는 400 INVALID_REQUEST, 속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "날짜나 상태 형식 오류: INVALID_REQUEST",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listCompletionRequests(Long userId, @ParameterObject MissionSearchRequest request);

    @Operation(summary = "미션 상세",
        description = "가족 구성원이 생성자·담당 자녀, 가장 최근 인증과 반려 사유를 조회한다. "
            + "미션이 없거나 다른 가족의 미션이면 404 MISSION_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionDetailResponse> getMission(Long userId, Long id);

    @Operation(summary = "미션 이력",
        description = "가족 구성원이 미션의 행동 이력을 ID 오름차순으로 조회한다. "
            + "미션이 없거나 다른 가족의 미션이면 404 MISSION_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionHistoryResponse>> listMissionHistories(Long userId, Long id);
}
