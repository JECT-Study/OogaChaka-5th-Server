package com.ject.oogachaka.user.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.multipart.MultipartFile;

/** UserController의 Swagger 문서. 컨트롤러가 이 인터페이스를 구현하면 springdoc이 여기 어노테이션을 읽는다. */
@Tag(name = "사용자", description = "로그인한 사용자의 프로필 조회·수정")
public interface UserControllerDocs {

    @Operation(summary = "내 프로필 조회",
        description = "닉네임, 프로필 이미지 URL, 가족 내 역할을 조회한다. 가족이 없으면 역할은 null이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserProfileResponse> getMyProfile(@Parameter(hidden = true) Long userId);

    @Operation(summary = "내 프로필 수정",
        description = "닉네임과 프로필 이미지 URL 중 생략하거나 null인 항목은 바꾸지 않는다. 자녀가 요청하면 403 FORBIDDEN을 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserProfileResponse> updateMyProfile(@Parameter(hidden = true) Long userId, UserProfileUpdateRequest request);

    @Operation(summary = "내 프로필 이미지 업로드",
        description = "multipart/form-data의 request(application/json: nickname 선택)와 file(필수 PNG/JPEG, 1~5242880바이트)을 보낸다. "
            + "부모와 가족 미소속 사용자만 가능하며 URL과 파일을 동시에 지정할 수 없다. 저장과 프로필 변경은 함께 커밋/롤백된다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserProfileResponse> uploadMyProfileImage(@Parameter(hidden = true) Long userId,
        UserProfileUpdateRequest request, MultipartFile file);
}
