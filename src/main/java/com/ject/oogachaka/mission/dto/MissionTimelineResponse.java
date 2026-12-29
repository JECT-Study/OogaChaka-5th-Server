package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record MissionTimelineResponse(
    @Schema(description = "미션 순번 오름차순 항목. 기본 최대 30개") List<MissionTimelineItem> items,
    @Schema(description = "마지막으로 반환한 순번의 미션 전용 커서. 빈 결과여도 재접속·새 항목 조회를 위해 보존한다.") String nextCursor,
    @Schema(description = "이번 조회 시점에 추가 항목이 있으면 true. false여도 나중에 같은 nextCursor로 새 항목을 조회할 수 있다.") boolean hasMore) {
}
