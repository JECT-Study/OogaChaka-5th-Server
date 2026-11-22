package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;

public record MissionUserResponse(
    @Schema(description = "사용자 ID", example = "42") Long userId,
    @Schema(description = "사용자 닉네임", example = "차카") String nickname,
    @Schema(description = "가족 내 역할", example = "CHILD") FamilyRole familyRole) {

    public static MissionUserResponse of(User user, FamilyRole role) {
        return new MissionUserResponse(user.getId(), user.getNickname(), role);
    }
}
