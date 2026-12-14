package com.ject.oogachaka.user.dto;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;

public record UserProfileResponse(
    @Schema(description = "앱 사용자 ID", example = "42") Long userId,
    @Schema(description = "닉네임", example = "구름") String nickname,
    @Schema(description = "프로필 이미지 URL. /api/v1/images/{id}는 Bearer 인증으로 읽는다", example = "https://example.com/profile.png", nullable = true) String profileImageUrl,
    @Schema(description = "가족 내 역할. 가족이 없으면 null이다.", example = "PARENT", nullable = true) FamilyRole familyRole
) {
    public static UserProfileResponse of(User user, FamilyRole familyRole) {
        return new UserProfileResponse(user.getId(), user.getNickname(), user.getProfileImageUrl(), familyRole);
    }
}
