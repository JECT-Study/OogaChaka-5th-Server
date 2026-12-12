package com.ject.oogachaka.user.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.user.dto.UserPushPreferenceRequest;
import com.ject.oogachaka.user.dto.UserPushPreferenceResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "사용자", description = "로그인한 사용자의 계정 설정")
public interface UserPushPreferenceControllerDocs {

    @Operation(summary = "내 전체 푸시 수신 설정 조회",
        description = "기존·신규 사용자 모두 기본값은 true다. 계정의 모든 등록 기기에 적용된다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserPushPreferenceResponse> getPushPreference(@Parameter(hidden = true) Long userId);

    @Operation(summary = "내 전체 푸시 수신 설정 변경",
        description = "enabled는 필수다. 부모·자녀 모두 본인 계정만 변경하며 기기 토큰을 삭제하지 않는다. "
            + "OS 권한·마케팅 동의와 독립적이다. 같은 값으로 반복 요청해도 성공한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserPushPreferenceResponse> updatePushPreference(
        @Parameter(hidden = true) Long userId, UserPushPreferenceRequest request);
}
