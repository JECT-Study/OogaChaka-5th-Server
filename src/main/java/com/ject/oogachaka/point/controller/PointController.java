package com.ject.oogachaka.point.controller;

import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.point.dto.PointBalanceResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.service.PointService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/points")
@RequiredArgsConstructor
public class PointController implements PointControllerDocs {

    private final PointService pointService;

    @GetMapping("/me")
    public ApiResponse<PointBalanceResponse> getBalance(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(pointService.getBalance(userId));
    }

    @GetMapping("/me/history")
    public ApiResponse<PointHistoryResponse> getHistory(@AuthenticationPrincipal Long userId,
                                                         @RequestParam(required = false) Integer page,
                                                         @RequestParam(required = false) Integer size,
                                                         @RequestParam(required = false) String type,
                                                         @RequestParam(required = false) String from,
                                                         @RequestParam(required = false) String to) {
        return ApiResponse.success(pointService.getHistory(userId, page, size, type, from, to));
    }
}
