package com.ject.oogachaka.mission.enums;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 저장 상태·마감일별 배정 미션의 분류를 검증한다. DB나 HTTP는 사용하지 않는다. */
class MissionListViewTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    // 제안은 배정 목록에서 제외하고, 완료는 항상 종료, 승인 대기는 항상 진행 중이며 미인증·재도전은 다음 날 종료된다.
    @ParameterizedTest
    @CsvSource({
        "PROPOSED, -1, false, false, false", "PROPOSED, 0, false, false, false",
        "PROPOSAL_REJECTED, 1, false, false, false",
        "TODO, -1, true, false, true", "TODO, 0, true, true, false", "TODO, 1, true, true, false",
        "REJECTED, -1, true, false, true", "REJECTED, 0, true, true, false", "REJECTED, 1, true, true, false",
        "COMPLETED, -1, true, false, true", "COMPLETED, 0, true, false, true", "COMPLETED, 1, true, false, true",
        "VERIFICATION_REQUESTED, -1, true, true, false", "VERIFICATION_REQUESTED, 0, true, true, false",
        "VERIFICATION_REQUESTED, 1, true, true, false"
    })
    void 배정_상태와_마감에_맞게_중복_없이_분류한다(MissionStatus status, int deadlineOffset,
        boolean all, boolean active, boolean ended) {
        LocalDate deadline = TODAY.plusDays(deadlineOffset);
        assertThat(MissionListView.ALL.includes(status, deadline, TODAY)).isEqualTo(all);
        assertThat(MissionListView.IN_PROGRESS.includes(status, deadline, TODAY)).isEqualTo(active);
        assertThat(MissionListView.ENDED.includes(status, deadline, TODAY)).isEqualTo(ended);
        assertThat(active && ended).isFalse();
        assertThat(active || ended).isEqualTo(all);
    }
}
