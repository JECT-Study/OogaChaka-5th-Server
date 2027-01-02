package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Arrays;
import java.util.List;

@Schema(description = "미션 등록 전 앱에 표시할 분류·난이도·서버 지급액. 경험치는 기존 캐릭터 정책을 따른다")
public record MissionPolicyResponse(List<CategoryOption> categories, List<DifficultyOption> difficulties) {
    public static MissionPolicyResponse create() {
        return new MissionPolicyResponse(Arrays.stream(MissionCategory.values())
            .map(value -> new CategoryOption(value, value.getLabel())).toList(),
            Arrays.stream(MissionDifficulty.values())
                .map(value -> new DifficultyOption(value, value.getLabel(), value.getRewardPoint())).toList());
    }

    public record CategoryOption(MissionCategory code, String label) { }
    public record DifficultyOption(MissionDifficulty code, String label, long rewardPoint) { }
}
