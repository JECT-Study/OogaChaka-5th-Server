package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;

public record MissionUserResponse(
    @Schema(description = "사용자 ID", example = "42") Long userId,
    @Schema(description = "사용자 닉네임", example = "차카") String nickname,
    @Schema(description = "가족 내 역할", example = "CHILD") FamilyRole familyRole) {

    // 미션을 만들거나 처리하는 사람은 담당 자녀 아니면 부모다.
    public static MissionUserResponse of(User user, Mission mission) {
        FamilyRole role = user.getId().equals(mission.getAssignedChildId()) ? FamilyRole.CHILD : FamilyRole.PARENT;
        return new MissionUserResponse(user.getId(), user.getNickname(), role);
    }
}
