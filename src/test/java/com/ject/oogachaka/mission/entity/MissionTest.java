package com.ject.oogachaka.mission.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.enums.MissionStatus;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** DB 없이 미션 엔티티의 기간 검증과 등록·완료 인증의 상태 전이를 검증한다. */
class MissionTest {

    private static final LocalDate START_DATE = LocalDate.of(2026, 5, 30);
    private static final LocalDate END_DATE = START_DATE.plusDays(2);

    // 이미 완료된 미션에 다시 인증을 요청하면 MISSION_INVALID_STATUS로 거절한다.
    @Test
    void 완료된_미션은_다시_인증을_요청할_수_없다() {
        Mission mission = createMission();
        mission.requestCompletion();
        mission.approveCompletion();

        assertThatThrownBy(mission::requestCompletion)
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MISSION_INVALID_STATUS));
    }

    // 완료 인증이 반려된 뒤 다시 인증을 요청하면 부모 확인 대기 상태가 된다.
    @Test
    void 완료_인증이_반려되면_재도전할_수_있다() {
        Mission mission = createMission();
        mission.requestCompletion();
        mission.rejectCompletion();

        mission.requestCompletion();

        assertThat(mission.getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
    }

    // 확인 대기 중인 인증을 승인하면 미션이 완료되고 완료 시각을 기록한다.
    @Test
    void 인증을_승인하면_완료_상태와_시각을_기록한다() {
        Mission mission = createMission();
        mission.requestCompletion();

        mission.approveCompletion();

        assertThat(mission.getStatus()).isEqualTo(MissionStatus.COMPLETED);
        assertThat(mission.getCompletedAt()).isNotNull();
    }

    // 종료일이 시작일보다 하루 이르면 INVALID_SCHEDULE_TIME으로 미션 생성을 거절한다.
    @Test
    void 종료일이_시작일보다_이르면_미션을_만들_수_없다() {
        assertThatThrownBy(() -> Mission.create(1L, 2L, 3L, "책 읽기", "한 권 읽기",
                START_DATE, START_DATE.minusDays(1), 10))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_SCHEDULE_TIME));
    }

    // 반려된 등록 요청을 고쳐 제출하면 수정한 내용·기간·포인트로 다시 승인을 기다린다.
    @Test
    void 반려된_등록_요청을_수정해_재요청한다() {
        Mission mission = Mission.propose(1L, 3L, "책 읽기", "한 권 읽기", START_DATE, END_DATE, 10);
        mission.rejectRegistration();
        LocalDate newStartDate = START_DATE.plusDays(1);
        LocalDate newEndDate = END_DATE.plusDays(1);

        mission.resubmitRegistration("동화책 읽기", "두 권 읽기", newStartDate, newEndDate, null,
            com.ject.oogachaka.mission.enums.MissionDifficulty.MEDIUM, 300L);

        assertThat(mission.getStatus()).isEqualTo(MissionStatus.PROPOSED);
        assertThat(mission.getTitle()).isEqualTo("동화책 읽기");
        assertThat(mission.getContent()).isEqualTo("두 권 읽기");
        assertThat(mission.getStartAt()).isEqualTo(newStartDate.atStartOfDay());
        assertThat(mission.getEndAt()).isEqualTo(newEndDate.atStartOfDay());
        assertThat(mission.getRewardPoint()).isEqualTo(300);
    }

    // 이틀 전에 요청한 미션을 승인하면 시작일이 승인한 날로 바뀌고,
    // 종료일이 이미 지난 요청은 INVALID_SCHEDULE_TIME으로 거절해 요청한 날과 승인 대기 상태를 그대로 둔다.
    @Test
    void 등록을_승인하면_시작일이_승인한_날이_되고_종료일이_지난_요청은_승인할_수_없다() {
        Mission mission = Mission.propose(1L, 3L, "책 읽기", "한 권 읽기", START_DATE, END_DATE, 10);
        mission.approveRegistration(END_DATE, 2L, null);

        assertThat(mission.getStatus()).isEqualTo(MissionStatus.TODO);
        assertThat(mission.getStartDate()).isEqualTo(END_DATE);

        Mission expired = Mission.propose(1L, 3L, "책 읽기", "한 권 읽기", START_DATE, END_DATE, 10);
        assertThatThrownBy(() -> expired.approveRegistration(END_DATE.plusDays(1), 2L, null))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_SCHEDULE_TIME));
        assertThat(expired.getStatus()).isEqualTo(MissionStatus.PROPOSED);
        assertThat(expired.getStartDate()).isEqualTo(START_DATE);
    }

    private Mission createMission() {
        return Mission.create(1L, 2L, 3L, "책 읽기", "한 권 읽기", START_DATE, END_DATE, 10);
    }
}
