package com.ject.oogachaka.user.controller;

import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.user.dto.UserPushPreferenceRequest;
import com.ject.oogachaka.user.dto.UserPushPreferenceResponse;
import com.ject.oogachaka.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me/push-preference")
@RequiredArgsConstructor
public class UserPushPreferenceController implements UserPushPreferenceControllerDocs {

    private final UserService userService;

    @GetMapping
    public ApiResponse<UserPushPreferenceResponse> getPushPreference(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(userService.getPushPreference(userId));
    }

    @PutMapping
    public ApiResponse<UserPushPreferenceResponse> updatePushPreference(
        @AuthenticationPrincipal Long userId, @Valid @RequestBody UserPushPreferenceRequest request
    ) {
        return ApiResponse.success(userService.updatePushPreference(userId, request));
    }
}
