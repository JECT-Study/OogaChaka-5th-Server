package com.ject.oogachaka.point.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.point.dto.PointHistoryItemResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * JVM 기본 시간대가 UTC가 아니어도 이력 생성 시각이 UTC로 저장·응답·조회되는지 실제 MySQL로 검증한다.
 * 시계는 고정하지 않고 실제 시스템 시계를 쓴다.
 */
class PointHistoryTimeZoneIntegrationTest extends MySqlIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // 저장·응답 시각이 실제 순간과 다를 수 있는 허용 오차. 9시간 어긋남과 확실히 구분된다.
    private static final Duration TOLERANCE = Duration.ofSeconds(5);

    @Autowired
    private PointService pointService;

    // 서울 시간대 JVM에서 적립해도 DB 값·응답 createdAt이 실제 UTC 순간이고, UTC 기간 조회에만 걸린다.
    @Test
    void 서울_시간대_JVM에서도_이력_생성_시각을_UTC로_저장하고_조회한다() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(SEOUL));
        // 드라이버는 연결 시점 시간대를 세션 시간대로 쓴다. 서울 시간대로 시작한 서버처럼 커넥션을 새로 맺는다.
        evictConnections();
        try {
            Long childId = saveChildWithPoint(0);

            Instant before = Instant.now();
            PointLedgerEntry entry = pointService.earn(childId, 10, PointReason.TASK_REWARD, PointReferenceType.TASK, 1L);
            Instant after = Instant.now();

            // 드라이버의 시간대 변환 없이 DB에 남은 DATETIME 문자열 그대로 UTC 벽시계인지 본다.
            String stored = new JdbcTemplate(dataSource).queryForObject(
                "select date_format(created_at, '%Y-%m-%dT%H:%i:%s.%f') from point_hist where id = ?",
                String.class, entry.pointHistoryId());
            assertThat(LocalDateTime.parse(stored).toInstant(ZoneOffset.UTC))
                .isBetween(before.minus(TOLERANCE), after.plus(TOLERANCE));

            // UTC 기간(Z): 생성 순간을 포함하므로 조회된다. 응답 createdAt도 실제 UTC 순간이다.
            PointHistoryResponse utcRange = pointService.getHistory(childId, 0, 20, null,
                utc(before.minusSeconds(60)), utc(after.plusSeconds(60)));
            assertThat(utcRange.items()).singleElement().satisfies(item -> {
                assertThat(item.pointHistoryId()).isEqualTo(entry.pointHistoryId());
                assertThat(item.createdAt().getOffset()).isEqualTo(ZoneOffset.UTC);
                assertThat(item.createdAt().toInstant()).isBetween(before.minus(TOLERANCE), after.plus(TOLERANCE));
            });

            // 같은 순간을 +09:00으로 보내도 같은 구간이므로 조회된다.
            PointHistoryResponse seoulOffsetRange = pointService.getHistory(childId, 0, 20, null,
                seoul(before.minusSeconds(60)), seoul(after.plusSeconds(60)));
            assertThat(seoulOffsetRange.items()).extracting(PointHistoryItemResponse::pointHistoryId)
                .containsExactly(entry.pointHistoryId());

            // KST 벽시계를 UTC로 착각한 구간(9시간 뒤)에는 걸리지 않는다.
            PointHistoryResponse kstAsUtcRange = pointService.getHistory(childId, 0, 20, null,
                kstWallClockAsUtc(before.minusSeconds(60)), kstWallClockAsUtc(after.plusSeconds(60)));
            assertThat(kstAsUtcRange.items()).isEmpty();
            assertThat(kstAsUtcRange.totalElements()).isZero();
        } finally {
            TimeZone.setDefault(original);
            // 다른 테스트가 원래 시간대로 맺은 커넥션을 쓰게 한다.
            evictConnections();
        }
    }

    private static String utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC).toString();
    }

    private static String seoul(Instant instant) {
        return instant.atZone(SEOUL).toOffsetDateTime().toString();
    }

    private static String kstWallClockAsUtc(Instant instant) {
        return LocalDateTime.ofInstant(instant, SEOUL).atOffset(ZoneOffset.UTC).toString();
    }
}
