package com.ject.oogachaka.mission.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** DB 없이 실제 조건 변경·기존 행·누락 버전의 도메인 경계를 확인한다. */
class MissionConditionVersionTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 29);

    // 신규 미션과 의미 없는 동일값 수정은 버전 0을 유지해 기존 앱의 버전 없는 인증을 허용한다.
    @Test
    void 미변경과_동일값_수정은_기존_요청을_유지한다() {
        Mission mission = mission();
        mission.updateBeforeFirstCompletion("책", "내용", DATE, MissionCategory.OTHER, null, 37L);
        mission.updateBeforeFirstCompletion(null, null, null, null, null, null);
        assertThat(mission.getConditionVersion()).isZero();
        mission.validateConditionVersion(null);
        mission.validateConditionVersion(0L);
    }

    // 제목·내용·마감·분류·난이도 중 하나라도 실제로 바뀌면 한 수정당 버전을 한 번만 올린다.
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void 실제_조건_변경은_옛_버전과_누락을_거절한다(int field) {
        Mission mission = mission();
        mission.updateBeforeFirstCompletion(field == 0 ? "새 제목" : null, field == 1 ? "" : null,
            field == 2 ? DATE.plusDays(1) : null, field == 3 ? MissionCategory.READING : null,
            field == 4 ? MissionDifficulty.HIGH : null, null);
        assertThat(mission.getConditionVersion()).isEqualTo(1);
        assertChanged(() -> mission.validateConditionVersion(null));
        assertChanged(() -> mission.validateConditionVersion(0L));
        mission.validateConditionVersion(1L);
        mission.updateBeforeFirstCompletion("두 번째", "다른 내용", null, null, null, null);
        assertThat(mission.getConditionVersion()).isEqualTo(2);
        assertChanged(() -> mission.validateConditionVersion(1L));
    }

    // 과거 행은 수정 여부가 불명확하면 양수로 시작해 조회로 받은 최신값을 확인해야 한다.
    @Test
    void 과거_양수_버전은_생략을_허용하지_않는다() {
        Mission mission = mission();
        ReflectionTestUtils.setField(mission, "conditionVersion", 1L);
        assertChanged(() -> mission.validateConditionVersion(null));
        mission.validateConditionVersion(1L);
    }

    // 금액 충돌과 버전 상한 실패가 제목·보상·버전을 일부만 바꾸지 않도록 막는다.
    @Test
    void 거절된_수정은_조건과_버전을_보존한다() {
        Mission mission = mission();
        assertThatThrownBy(() -> mission.updateBeforeFirstCompletion("조작", null, null, null,
            MissionDifficulty.HIGH, 100L)).isInstanceOf(BusinessException.class);
        assertThat(mission.getConditionVersion()).isZero();
        assertThat(mission.getTitle()).isEqualTo("책");
        assertThat(mission.getRewardPoint()).isEqualTo(37);
        ReflectionTestUtils.setField(mission, "conditionVersion", Long.MAX_VALUE);
        assertThatThrownBy(() -> mission.updateBeforeFirstCompletion("초과", null, null, null, null, null))
            .isInstanceOf(BusinessException.class);
        assertThat(mission.getTitle()).isEqualTo("책");
    }

    // 제안 확정·재제안에서 실제 조건이 달라진 경우도 옛 사진 준비 버전을 그대로 재사용하지 못한다.
    @Test
    void 부모_난이도_확정과_재제안의_변경도_구분한다() {
        Mission proposal = Mission.propose(1L, 3L, "책", "내용", DATE, DATE, 100);
        proposal.initializePolicy(null, MissionDifficulty.LOW);
        proposal.approveRegistration(DATE, 2L, MissionDifficulty.HIGH);
        assertThat(proposal.getConditionVersion()).isEqualTo(1);
        assertChanged(() -> proposal.validateConditionVersion(0L));
        Mission rejected = Mission.propose(1L, 3L, "책", "내용", DATE, DATE, 100);
        rejected.rejectRegistration();
        rejected.resubmitRegistration("책", "내용", DATE, DATE, null, null, null);
        assertThat(rejected.getConditionVersion()).isZero();
        rejected.rejectRegistration();
        rejected.resubmitRegistration("새 제목", "내용", DATE, DATE, null, null, null);
        assertThat(rejected.getConditionVersion()).isEqualTo(1);
    }

    private Mission mission() {
        return Mission.create(1L, 2L, 3L, "책", "내용", DATE, DATE, 37);
    }

    private void assertChanged(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.MISSION_CONDITIONS_CHANGED));
    }
}
