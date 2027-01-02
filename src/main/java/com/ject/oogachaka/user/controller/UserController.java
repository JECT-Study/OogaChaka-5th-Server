package com.ject.oogachaka.user.controller;

import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import com.ject.oogachaka.user.service.UserProfileService;
import com.ject.oogachaka.user.service.UserWithdrawalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController implements UserControllerDocs {

    private final UserProfileService userProfileService;
    private final UserWithdrawalService userWithdrawalService;

    @DeleteMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Void> withdraw(@AuthenticationPrincipal Long userId) {
        userWithdrawalService.withdraw(userId);
        return ApiResponse.success();
    }

    @GetMapping("/me")
    public ApiResponse<UserProfileResponse> getMyProfile(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(userProfileService.getMyProfile(userId));
    }

    @PatchMapping("/me")
    public ApiResponse<UserProfileResponse> updateMyProfile(
        @AuthenticationPrincipal Long userId, @Valid @RequestBody UserProfileUpdateRequest request
    ) {
        return ApiResponse.success(userProfileService.updateMyProfile(userId, request));
    }

    @PatchMapping(value = "/me", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UserProfileResponse> uploadMyProfileImage(
        @AuthenticationPrincipal Long userId,
        @Valid @RequestPart("request") UserProfileUpdateRequest request,
        @RequestPart("file") MultipartFile file
    ) {
        return ApiResponse.success(userProfileService.updateMyProfile(userId, request, file));
    }
}
