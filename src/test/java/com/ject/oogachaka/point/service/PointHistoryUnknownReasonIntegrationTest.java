package com.ject.oogachaka.point.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.point.dto.PointHistoryItemResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 이 버전의 PointReason에 없는 사유(이후 버전이 남긴 행)가 있어도 이력 조회가 실패하지 않고,
 * 저장된 문자열을 그대로 돌려주는지 실제 MySQL로 검증한다. 롤백 대상 버전이 새 사유를 읽을 수 있어야 한다.
 */
class PointHistoryUnknownReasonIntegrationTest extends MySqlIntegrationTest {

    private static final String UNKNOWN_REASON = "FUTURE_REASON_X";

    @Autowired
    private PointService pointService;

    @Autowired
    private PointHistRepository pointHistRepository;

    // 알려진 사유는 이전과 같은 문자열로, 모르는 사유는 저장된 원문 그대로, 사유 없는 행은 null로 응답한다.
    @Test
    void 모르는_사유가_있어도_이력을_조회하고_원문을_돌려준다() {
        Long childId = saveChildWithPoint(0);
        PointLedgerEntry known = pointService.earn(childId, 10, PointReason.TASK_REWARD, PointReferenceType.TASK, 1L);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Long unknownId = insertRaw(jdbc, childId, UNKNOWN_REASON);
        Long nullId = insertRaw(jdbc, childId, null);

        PointHistoryResponse response = pointService.getHistory(childId, 0, 20, null, null, null);

        assertThat(response.totalElements()).isEqualTo(3);
        Map<Long, PointHistoryItemResponse> byId = response.items().stream()
            .collect(Collectors.toMap(PointHistoryItemResponse::pointHistoryId, Function.identity()));
        assertThat(byId.get(known.pointHistoryId()).reason()).isEqualTo("TASK_REWARD");
        assertThat(byId.get(known.pointHistoryId()).referenceType()).isEqualTo("TASK");
        assertThat(byId.get(unknownId).reason()).isEqualTo(UNKNOWN_REASON);
        assertThat(byId.get(nullId).reason()).isNull();
    }

    // 쓰기는 enum 이름을 그대로 저장하고, 모르는 사유 행을 엔티티로 읽고 커밋해도 원문을 바꾸지 않는다.
    @Test
    void 모르는_사유_행을_읽어도_저장값을_바꾸지_않는다() {
        Long childId = saveChildWithPoint(100);
        PointLedgerEntry gacha = pointService.spend(childId, 10, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 1L);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Long unknownId = insertRaw(jdbc, childId, UNKNOWN_REASON);

        assertThat(storedReason(jdbc, gacha.pointHistoryId())).isEqualTo("CHARACTER_GACHA");
        assertThat(gacha.reason()).isEqualTo(PointReason.CHARACTER_GACHA);

        newTransaction().executeWithoutResult(status -> {
            PointHist row = pointHistRepository.findById(unknownId).orElseThrow();
            assertThat(row.getReasonCode()).isEqualTo(UNKNOWN_REASON);
            assertThat(row.getReason()).isNull();
            PointHist knownRow = pointHistRepository.findById(gacha.pointHistoryId()).orElseThrow();
            assertThat(knownRow.getReason()).isEqualTo(PointReason.CHARACTER_GACHA);
        });

        assertThat(storedReason(jdbc, unknownId)).isEqualTo(UNKNOWN_REASON);
        assertThat(storedReason(jdbc, gacha.pointHistoryId())).isEqualTo("CHARACTER_GACHA");
    }

    private static Long insertRaw(JdbcTemplate jdbc, Long userId, String reason) {
        jdbc.update("""
            insert into point_hist (user_id, amount, reason, point_reference_type, point_reference_id, after_point, created_at)
            values (?, 0, ?, null, null, 0, utc_timestamp(6))
            """, userId, reason);
        return jdbc.queryForObject("select max(id) from point_hist where user_id = ?", Long.class, userId);
    }

    private static String storedReason(JdbcTemplate jdbc, Long id) {
        return jdbc.queryForObject("select reason from point_hist where id = ?", String.class, id);
    }
}
