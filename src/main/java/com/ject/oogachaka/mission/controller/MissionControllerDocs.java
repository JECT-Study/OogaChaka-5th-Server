package com.ject.oogachaka.mission.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;

@Tag(name = "미션", description = "가족 미션 등록, 완료 인증 및 조회")
public interface MissionControllerDocs {

    @Operation(summary = "미션 생성 또는 등록 요청",
        description = "부모가 생성하면 자녀에게 TODO로 배정하고, 자녀가 요청하면 PROPOSED로 등록한다. "
            + "기간 오류는 400 INVALID_SCHEDULE_TIME, 가족이나 담당할 자녀가 없으면 404 FAMILY_NOT_FOUND 또는 FAMILY_CHILD_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> createMission(@Parameter(hidden = true) Long userId, MissionCreateRequest request);

    @Operation(summary = "등록 요청 승인·반려",
        description = "같은 가족의 부모가 PROPOSED를 승인하면 TODO, 사유를 남겨 반려하면 PROPOSAL_REJECTED가 된다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> decideRegistration(@Parameter(hidden = true) Long userId, Long id, MissionDecisionRequest request);

    @Operation(summary = "등록 재요청",
        description = "처음 요청한 자녀가 내용을 고쳐 PROPOSAL_REJECTED를 PROPOSED로 되돌린다. "
            + "권한 오류는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> resubmitRegistration(@Parameter(hidden = true) Long userId, Long id, MissionCreateRequest request);

    @Operation(summary = "완료 인증 요청·재도전",
        description = "담당 자녀가 사진으로 인증하면 TODO 또는 REJECTED가 VERIFICATION_REQUESTED로 바뀐다. "
            + "권한 오류는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> requestCompletion(@Parameter(hidden = true) Long userId, Long id, MissionCompletionRequest request);

    @Operation(summary = "완료 인증 승인·반려",
        description = "같은 가족의 부모가 VERIFICATION_REQUESTED를 승인하면 COMPLETED가 되고 자녀에게 포인트를 지급하며, 반려하면 REJECTED가 된다. "
            + "자녀는 403 FORBIDDEN, 미션을 찾을 수 없으면 404 MISSION_NOT_FOUND, 상태 충돌은 409 MISSION_INVALID_STATUS, 사유 누락은 400 INVALID_REQUEST다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionResponse> decideCompletion(@Parameter(hidden = true) Long userId, Long id, MissionDecisionRequest request);

    @Operation(summary = "날짜별 미션 요약",
        description = "가족 구성원이 지정한 날짜의 등록된 미션 수와 완료·미완료 수를 조회한다. "
            + "날짜 누락은 400 INVALID_REQUEST, 가족 미가입은 404 FAMILY_NOT_FOUND다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionSummaryResponse> getMissionSummary(@Parameter(hidden = true) Long userId,
        @Parameter(description = "조회할 날짜(yyyy-MM-dd, 클라이언트 기준)", example = "2026-11-22") LocalDate date);

    @Operation(summary = "날짜별 미션 목록",
        description = "가족 구성원이 지정한 날짜에 포함되는 미션을 등록 반려 상태만 제외하고 ID 오름차순으로 조회한다. "
            + "날짜 누락은 400 INVALID_REQUEST, 가족 미가입은 404 FAMILY_NOT_FOUND다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listMissions(@Parameter(hidden = true) Long userId,
        @Parameter(description = "조회할 날짜(yyyy-MM-dd, 클라이언트 기준)", example = "2026-11-22") LocalDate date);

    @Operation(summary = "등록 요청 목록",
        description = "가족 구성원이 처리된 미션까지 마지막 등록 요청이 최근인 순서로 조회하며, 날짜를 지정하면 해당 날짜의 PROPOSED만 반환한다. "
            + "속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listRegistrationRequests(@Parameter(hidden = true) Long userId,
        @Parameter(description = "조회할 날짜(yyyy-MM-dd, 클라이언트 기준)", example = "2026-11-22") LocalDate date);

    @Operation(summary = "완료 인증 목록",
        description = "가족 구성원이 처리된 미션까지 각 미션의 마지막 인증 요청이 최근인 순서로 조회한다. "
            + "속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionResponse>> listCompletionRequests(@Parameter(hidden = true) Long userId);

    @Operation(summary = "미션 상세",
        description = "가족 구성원이 생성자·담당 자녀, 가장 최근 인증과 반려 사유를 조회한다. "
            + "미션이 없거나 다른 가족의 미션이면 404 MISSION_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MissionDetailResponse> getMission(@Parameter(hidden = true) Long userId, Long id);

    @Operation(summary = "미션 이력",
        description = "가족 구성원이 미션의 행동 이력을 ID 오름차순으로 조회한다. "
            + "미션이 없거나 다른 가족의 미션이면 404 MISSION_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<List<MissionHistoryResponse>> listMissionHistories(@Parameter(hidden = true) Long userId, Long id);
}
