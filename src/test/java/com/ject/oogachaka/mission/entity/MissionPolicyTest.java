package com.ject.oogachaka.mission.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import com.ject.oogachaka.mission.enums.MissionStatus;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** DB 없이 신규 금액 검증·기존 약속 보존·첫 인증 후 변경 금지의 도메인 경계를 확인한다. */
class MissionPolicyTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);

    // 구버전 신규 금액 세 종류만 대응 난이도로 해석하며 서버 지급액과 일치한다.
    @ParameterizedTest
    @CsvSource({"100,LOW", "300,MEDIUM", "500,HIGH"})
    void 신규_구버전은_승인된_금액만_해석한다(long reward, MissionDifficulty expected) {
        assertThat(MissionDifficulty.resolveNew(null, reward)).isEqualTo(expected);
        assertThat(MissionDifficulty.resolveNew(expected, reward).getRewardPoint()).isEqualTo(reward);
    }

    // 0점·음수·표 밖 값은 기존 데이터에는 가능해도 신규 구버전 등록에서는 거절한다.
    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 99, 101, Long.MAX_VALUE})
    void 신규_임의_금액은_거절한다(long reward) {
        assertThatThrownBy(() -> MissionDifficulty.resolveNew(null, reward)).isInstanceOf(BusinessException.class);
    }

    // 신규 난이도와 금액이 충돌하거나 둘 다 누락되면 금액을 임의 보정하지 않고 거절한다.
    @Test
    void 신규_충돌과_누락을_거절한다() {
        assertThatThrownBy(() -> MissionDifficulty.resolveNew(MissionDifficulty.LOW, 500L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> MissionDifficulty.resolveNew(null, null)).isInstanceOf(BusinessException.class);
    }

    // 기존 0점과 비표준 약속은 제목·분류 변경과 부모의 미결 제안 승인으로 재계산하지 않는다.
    @ParameterizedTest
    @ValueSource(longs = {0, 37})
    void 기존_약속은_난이도를_바꾸기_전까지_보존한다(long reward) {
        Mission mission = Mission.create(1L, 2L, 3L, "책", null, TODAY, TODAY, reward);
        mission.updateBeforeFirstCompletion("새 제목", "", null, MissionCategory.READING, null, reward);
        assertThat(mission.getRewardPoint()).isEqualTo(reward);
        assertThat(mission.getDifficulty()).isNull();

        Mission proposal = Mission.propose(1L, 3L, "제안", null, TODAY, TODAY, reward);
        proposal.rejectRegistration();
        proposal.resubmitRegistration("재제안", null, TODAY, TODAY, null, null, null);
        proposal.approveRegistration(TODAY, 2L, null);
        assertThat(proposal.getRewardPoint()).isEqualTo(reward);
        assertThat(proposal.getDifficulty()).isNull();
        assertThat(proposal.getAssignedParentId()).isEqualTo(2L);
    }

    // 동일 난이도는 약속 금액을 유지하고 실제 변경만 재계산하며 금액 단독 조작은 거절한다.
    @Test
    void 난이도_변경만_재계산하고_충돌은_원상태를_유지한다() {
        Mission mission = Mission.create(1L, 2L, 3L, "책", null, TODAY, TODAY, 37);
        mission.updateBeforeFirstCompletion(null, null, null, null, MissionDifficulty.LOW, null);
        assertThat(mission.getRewardPoint()).isEqualTo(100);
        mission.updateBeforeFirstCompletion(null, null, null, null, MissionDifficulty.LOW, null);
        assertThat(mission.getRewardPoint()).isEqualTo(100);
        assertThatThrownBy(() -> mission.updateBeforeFirstCompletion("조작", null, null, MissionCategory.HOBBY,
            MissionDifficulty.HIGH, 300L)).isInstanceOf(BusinessException.class);
        assertThat(mission.getTitle()).isEqualTo("책");
        assertThat(mission.getDifficulty()).isEqualTo(MissionDifficulty.LOW);
        assertThat(mission.getCategory()).isEqualTo(MissionCategory.OTHER);
    }

    // 인증 대기·반려 재도전·완료는 모두 첫 인증 시각을 유지하고 수정·삭제가 거절된다.
    @Test
    void 첫_인증_후에는_재도전과_완료를_거쳐도_변경할_수_없다() {
        Mission mission = Mission.create(1L, 2L, 3L, "책", null, TODAY, TODAY, 100);
        mission.requestCompletion();
        LocalDateTime first = mission.getFirstCompletionRequestedAt();
        assertBlocked(mission);
        mission.rejectCompletion();
        assertBlocked(mission);
        mission.requestCompletion();
        assertThat(mission.getFirstCompletionRequestedAt()).isEqualTo(first);
        mission.approveCompletion();
        assertBlocked(mission);
    }

    // 미배정 제안은 수정·삭제 대신 기존 승인·반려·재제안 절차를 따라야 한다.
    @Test
    void 배정_전_제안은_변경할_수_없다() {
        Mission mission = Mission.propose(1L, 3L, "책", null, TODAY, TODAY, 100);
        assertBlocked(mission);
        mission.rejectRegistration();
        assertThat(mission.getStatus()).isEqualTo(MissionStatus.PROPOSAL_REJECTED);
        assertBlocked(mission);
    }

    // 재제안의 난이도와 금액이 충돌하면 반려 상태·제목·분류·과거 약속을 일부라도 변경하지 않는다.
    @Test
    void 재제안_충돌은_기존_제안을_유지한다() {
        Mission mission = Mission.propose(1L, 3L, "과거", null, TODAY, TODAY, 37);
        mission.rejectRegistration();
        assertThatThrownBy(() -> mission.resubmitRegistration("조작", null, TODAY, TODAY,
            MissionCategory.HOBBY, MissionDifficulty.HIGH, 100L)).isInstanceOf(BusinessException.class);
        assertThat(mission.getStatus()).isEqualTo(MissionStatus.PROPOSAL_REJECTED);
        assertThat(mission.getTitle()).isEqualTo("과거");
        assertThat(mission.getCategory()).isEqualTo(MissionCategory.OTHER);
        assertThat(mission.getRewardPoint()).isEqualTo(37);
    }

    private void assertBlocked(Mission mission) {
        assertThatThrownBy(() -> mission.updateBeforeFirstCompletion("새 제목", null, null, null, null, null))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> mission.deleteBeforeFirstCompletion(TODAY.atStartOfDay())).isInstanceOf(BusinessException.class);
    }
}
