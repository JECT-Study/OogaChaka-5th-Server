package com.ject.oogachaka.mission.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import io.swagger.v3.oas.annotations.media.Schema;

@Getter
@RequiredArgsConstructor
@Schema(description = "LOW 하 100P, MEDIUM 중 300P, HIGH 상 500P. 신규 난이도와 금액 충돌은 거절하며 기존 약속 금액은 실제 난이도 변경 시에만 계산한다")
public enum MissionDifficulty {
    LOW("하", 100), MEDIUM("중", 300), HIGH("상", 500);

    private final String label;
    private final long rewardPoint;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static MissionDifficulty parse(Object value) {
        if (value instanceof String code) {
            return valueOf(code);
        }
        throw new IllegalArgumentException("난이도는 정의된 문자열 코드로 보내야 합니다.");
    }

    public static MissionDifficulty resolveNew(MissionDifficulty difficulty, Long rewardPoint) {
        if (difficulty != null) {
            if (rewardPoint != null && rewardPoint != difficulty.rewardPoint) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            return difficulty;
        }
        return Arrays.stream(values()).filter(value -> rewardPoint != null && value.rewardPoint == rewardPoint)
            .findFirst().orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REQUEST));
    }
}
