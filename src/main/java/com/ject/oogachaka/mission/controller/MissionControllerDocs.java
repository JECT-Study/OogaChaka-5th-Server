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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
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
        description = "같은 가족의 부모가 VERIFICATION_REQUESTED의 완료 승인에 성공하면 COMPLETED가 되고 담당 자녀에게 포인트·적립 이력과 설정된 경험치를 지급한다. 동일 인증에는 승인 성공 시 한 번만 지급한다. "
            + "가족 생성 시 새 자녀의 캐릭터를 하나 자동 생성하며, 기존 자녀의 캐릭터가 누락되어 있으면 완료 승인 트랜잭션 안에서 복구한다. "
            + "0점은 포인트 이력 없이 경험치만 지급한다. 실제 처리 실패 시 승인 상태·이력·보상과 해당 승인에서 복구한 캐릭터까지 모두 롤백된다. 반려하면 REJECTED가 된다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> decideCompletion(Long userId, Long id, MissionDecisionRequest request);

    @Operation(summary = "날짜별 미션 요약",
        description = "가족 구성원이 지정한 날짜의 등록된 미션 수와 완료·미완료 수를 조회한다. "
            + "날짜 누락·형식 오류는 400 INVALID_REQUEST, 가족 미가입은 404 FAMILY_NOT_FOUND다.",
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "날짜 누락·형식 오류: INVALID_REQUEST",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionSummaryResponse> getMissionSummary(Long userId,
        @Parameter(description = "조회할 날짜(yyyy-MM-dd, 클라이언트 기준)", example = "2026-11-22") LocalDate date);

    @Operation(summary = "날짜별 미션 목록",
        description = "가족 구성원이 date에 포함되는 미션을 ID 오름차순으로 조회한다. date는 필수다. "
            + "statuses를 보내면 그 상태만, 보내지 않으면 PROPOSAL_REJECTED만 빼고 조회한다. "
            + "날짜 누락·잘못된 날짜나 상태는 400 INVALID_REQUEST, 가족 미가입은 404 FAMILY_NOT_FOUND다.",
        parameters = @Parameter(name = "date", required = true,
            description = "필수 조회 날짜(yyyy-MM-dd). 미션 기간의 시작일과 종료일을 포함한다", example = "2026-11-22"),
        responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "날짜 누락·날짜나 상태 형식 오류: INVALID_REQUEST",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class)))},
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listMissions(Long userId, @ParameterObject MissionSearchRequest request);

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
