package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.enums.MissionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/** 미션 목록의 조회 조건. */
public record MissionSearchRequest(
    @Schema(description = "선택 조회 날짜. 생략하면 기간 제한 없이, 지정하면 시작일~종료일에 포함되는 미션만 조회", example = "2026-11-22") LocalDate date,
    @Schema(description = "이 상태의 미션만 조회. 여러 개를 보낼 수 있다", example = "[\"VERIFICATION_REQUESTED\"]")
    List<MissionStatus> statuses) {

    // 상태를 보내지 않으면 목록마다 정한 기본 상태로 조회한다.
    public Collection<MissionStatus> statusesOr(Collection<MissionStatus> defaultStatuses) {
        return statuses == null || statuses.isEmpty() ? defaultStatuses : statuses;
    }
}
