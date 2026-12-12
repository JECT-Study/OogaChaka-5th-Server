package com.ject.oogachaka.user.dto;

import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;

public record UserPushPreferenceResponse(
    @Schema(description = "계정의 전체 푸시 수신 여부. 기본값은 true", example = "true") boolean enabled
) {
    public static UserPushPreferenceResponse from(User user) {
        return new UserPushPreferenceResponse(user.isPushEnabled());
    }
}
