package com.ject.oogachaka.mission.controller;

import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.mission.dto.MissionTextRequest;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.dto.MissionTimelineResponse;
import com.ject.oogachaka.mission.service.MissionConversationService;
import com.ject.oogachaka.mission.service.MissionTimelineStreamService;
import com.ject.oogachaka.global.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/missions/{id}")
public class MissionConversationController implements MissionConversationControllerDocs {

    private final MissionConversationService conversation;
    private final MissionTimelineStreamService streams;

    @PostMapping(value = "/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<MissionTimelineItem> sendText(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @RequestBody MissionTextRequest request) {
        return ApiResponse.success(conversation.sendText(userId, id, request));
    }

    @GetMapping("/timeline")
    public ApiResponse<MissionTimelineResponse> timeline(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer size) {
        return ApiResponse.success(conversation.list(userId, id, cursor, size));
    }

    @GetMapping(value = "/timeline/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public void subscribe(@AuthenticationPrincipal Long userId, @PathVariable Long id,
        @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
        @RequestParam(required = false) String cursor,
        @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
        HttpServletRequest request, HttpServletResponse response) throws IOException {
        streams.subscribe(userId, id, authorization, cursor, lastEventId, request, response);
    }

    // 스트림 시작 전 오류도 Accept: text/event-stream과 무관하게 공통 JSON 오류를 반환한다.
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> conversationError(BusinessException failure) {
        return ResponseEntity.status(failure.getErrorCode().getHttpStatus()).contentType(MediaType.APPLICATION_JSON)
            .body(ApiResponse.error(failure.getErrorCode()));
    }
}
