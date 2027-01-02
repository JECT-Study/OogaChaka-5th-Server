package com.ject.oogachaka.family.controller;

import com.ject.oogachaka.auth.dto.SocialLoginResponse;
import com.ject.oogachaka.auth.service.TokenService;
import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.dto.FamilyInviteCodeResponse;
import com.ject.oogachaka.family.dto.FamilyJoinRequest;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.family.service.ChildJoinResult;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.code.SuccessCode;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.service.UserProfileService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/families")
@RequiredArgsConstructor
public class FamilyController implements FamilyControllerDocs {

    private final FamilyService familyService;
    private final TokenService tokenService;
    private final UserProfileService userProfileService;

    @PatchMapping(value = "/me/children/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<UserProfileResponse> updateChildProfile(@AuthenticationPrincipal Long userId,
        @PathVariable Long id, @Valid @RequestBody ChildProfileUpdateRequest request) {
        return ApiResponse.success(userProfileService.updateChildProfile(userId, id, request, null));
    }

    @PatchMapping(value = "/me/children/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<UserProfileResponse> uploadChildProfileImage(@AuthenticationPrincipal Long userId,
        @PathVariable Long id, @Valid @RequestPart("request") ChildProfileUpdateRequest request,
        @RequestPart("file") MultipartFile file) {
        return ApiResponse.success(userProfileService.updateChildProfile(userId, id, request, file));
    }

    @PostMapping
    public ApiResponse<FamilyResponse> createFamily(@AuthenticationPrincipal Long userId,
                                                   @Valid @RequestBody FamilyCreateRequest request) {
        return ApiResponse.success(SuccessCode.CREATED, familyService.createFamily(userId, request));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<FamilyResponse> createFamilyWithImage(@AuthenticationPrincipal Long userId,
        @Valid @RequestPart("request") FamilyCreateRequest request, @RequestPart("file") MultipartFile file) {
        return ApiResponse.success(SuccessCode.CREATED, familyService.createFamily(userId, request, file));
    }

    @GetMapping("/me")
    public ApiResponse<FamilyResponse> getMyFamily(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(familyService.getMyFamily(userId));
    }

    @PostMapping("/join")
    public ApiResponse<SocialLoginResponse> joinAsChild(@Valid @RequestBody FamilyJoinRequest request) {
        ChildJoinResult result = familyService.joinAsChild(request.inviteCode());
        // 소셜 로그인처럼 자녀 연결 기록이 커밋된 뒤에 토큰을 발급한다.
        return ApiResponse.success(new SocialLoginResponse(result.userId(), result.isNewUser(), tokenService.issue(result.userId())));
    }

    @PostMapping("/me/invite-code")
    public ApiResponse<FamilyInviteCodeResponse> reissueInviteCode(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(familyService.reissueInviteCode(userId));
    }
}
