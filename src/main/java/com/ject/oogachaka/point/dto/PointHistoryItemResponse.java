package com.ject.oogachaka.point.dto;

import com.ject.oogachaka.point.entity.PointHist;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

public record PointHistoryItemResponse(
    Long pointHistoryId,
    long amount,
    String reason,
    String referenceType,
    Long referenceId,
    long afterPoint,
    OffsetDateTime createdAt
) {
    public static PointHistoryItemResponse from(PointHist history) {
        return new PointHistoryItemResponse(
            history.getId(),
            history.getAmount(),
            history.getReason() == null ? null : history.getReason().name(),
            history.getPointReferenceType() == null ? null : history.getPointReferenceType().name(),
            history.getPointReferenceId(),
            history.getAfterPoint(),
            toUtc(history.getCreatedAt())
        );
    }

    private static OffsetDateTime toUtc(LocalDateTime time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
