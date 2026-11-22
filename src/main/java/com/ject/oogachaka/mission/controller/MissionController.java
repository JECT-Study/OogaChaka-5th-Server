package com.ject.oogachaka.mission.controller;

import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.code.SuccessCode;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import com.ject.oogachaka.mission.service.MissionService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/missions")
@RequiredArgsConstructor
public class MissionController implements MissionControllerDocs {

    private final MissionService missionService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<MissionResponse> createMission(@AuthenticationPrincipal Long userId,
        @Valid @RequestBody MissionCreateRequest request) {
        return ApiResponse.success(SuccessCode.CREATED, missionService.createMission(userId, request));
    }

    @PostMapping("/{id}/registration-decision")
    public ApiResponse<MissionResponse> decideRegistration(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestBody MissionDecisionRequest request) {
        return ApiResponse.success(missionService.decideRegistration(userId, id, request));
    }

    @PostMapping("/{id}/registration-requests")
    public ApiResponse<MissionResponse> resubmitRegistration(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestBody MissionCreateRequest request) {
        return ApiResponse.success(missionService.resubmitRegistration(userId, id, request));
    }

    @PostMapping("/{id}/completion-requests")
    public ApiResponse<MissionResponse> requestCompletion(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestBody MissionCompletionRequest request) {
        return ApiResponse.success(missionService.requestCompletion(userId, id, request));
    }

    @PostMapping("/{id}/completion-decision")
    public ApiResponse<MissionResponse> decideCompletion(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestBody MissionDecisionRequest request) {
        return ApiResponse.success(missionService.decideCompletion(userId, id, request));
    }

    @GetMapping("/summary")
    public ApiResponse<MissionSummaryResponse> getMissionSummary(@AuthenticationPrincipal Long userId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(missionService.getMissionSummary(userId, date));
    }

    @GetMapping
    public ApiResponse<List<MissionResponse>> listMissions(@AuthenticationPrincipal Long userId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(missionService.listMissions(userId, date));
    }

    @GetMapping("/registration-requests")
    public ApiResponse<List<MissionResponse>> listRegistrationRequests(@AuthenticationPrincipal Long userId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(missionService.listRegistrationRequests(userId, date));
    }

    @GetMapping("/completion-requests")
    public ApiResponse<List<MissionResponse>> listCompletionRequests(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(missionService.listCompletionRequests(userId));
    }

    @GetMapping("/{id}")
    public ApiResponse<MissionDetailResponse> getMission(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.success(missionService.getMission(userId, id));
    }

    @GetMapping("/{id}/histories")
    public ApiResponse<List<MissionHistoryResponse>> listMissionHistories(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.success(missionService.listMissionHistories(userId, id));
    }
}
