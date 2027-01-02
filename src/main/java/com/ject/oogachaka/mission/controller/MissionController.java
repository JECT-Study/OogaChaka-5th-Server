package com.ject.oogachaka.mission.controller;

import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.code.SuccessCode;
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
import com.ject.oogachaka.mission.enums.MissionListView;
import com.ject.oogachaka.mission.service.MissionService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/missions")
@RequiredArgsConstructor
public class MissionController implements MissionControllerDocs {

    private final MissionService missionService;

    @GetMapping("/policy")
    public ApiResponse<MissionPolicyResponse> getMissionPolicy() {
        return ApiResponse.success(MissionPolicyResponse.create());
    }

    @PatchMapping("/{id}")
    public ApiResponse<MissionResponse> updateMission(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestBody MissionUpdateRequest request) {
        return ApiResponse.success(missionService.updateMission(userId, id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteMission(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        missionService.deleteMission(userId, id);
        return ApiResponse.success();
    }

    @PostMapping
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

    @PostMapping(value = "/{id}/completion-requests", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MissionResponse> uploadCompletionImage(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestPart("request") MissionCompletionUploadRequest request, @RequestPart("file") MultipartFile file) {
        return ApiResponse.success(missionService.requestCompletion(userId, id, request, file));
    }

    @PostMapping("/{id}/completion-decision")
    public ApiResponse<MissionResponse> decideCompletion(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @Valid @RequestBody MissionDecisionRequest request) {
        return ApiResponse.success(missionService.decideCompletion(userId, id, request));
    }

    @GetMapping("/summary")
    public ApiResponse<MissionSummaryResponse> getMissionSummary(@AuthenticationPrincipal Long userId,
        MissionSearchRequest request, @RequestParam(required = false) MissionListView view) {
        return ApiResponse.success(missionService.getMissionSummary(userId, request, view));
    }

    @GetMapping
    public ApiResponse<List<MissionResponse>> listMissions(@AuthenticationPrincipal Long userId,
        MissionSearchRequest request, @RequestParam(required = false) MissionListView view) {
        return ApiResponse.success(missionService.listMissions(userId, request, view));
    }

    @GetMapping("/registration-requests")
    public ApiResponse<List<MissionResponse>> listRegistrationRequests(@AuthenticationPrincipal Long userId,
        MissionSearchRequest request) {
        return ApiResponse.success(missionService.listRegistrationRequests(userId, request));
    }

    @GetMapping("/completion-requests")
    public ApiResponse<List<MissionResponse>> listCompletionRequests(@AuthenticationPrincipal Long userId,
        MissionSearchRequest request) {
        return ApiResponse.success(missionService.listCompletionRequests(userId, request));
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
