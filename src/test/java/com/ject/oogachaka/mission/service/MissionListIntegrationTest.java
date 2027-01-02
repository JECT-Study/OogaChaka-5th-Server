package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.character.service.CharacterService;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSearchRequest;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionListView;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.repository.MissionHistoryRepository;
import com.ject.oogachaka.mission.repository.MissionRepository;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.entity.User;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 실제 MySQL·Flyway·서비스로 가족 범위, 기간 조건, 이력 중복과 조회 불변을 검증한다. HTTP는 포함하지 않는다. */
@Import({MissionService.class, MissionListIntegrationTest.FixedTime.class})
class MissionListIntegrationTest extends MySqlIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
    private static final MissionSearchRequest NO_DATE = new MissionSearchRequest(null, null);

    @Autowired private MissionService service;
    @Autowired private MissionRepository missions;
    @Autowired private MissionHistoryRepository histories;
    @MockitoBean private CharacterService characterService;

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedTime {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-12-18T15:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    // 과거·미래·형제 미션도 날짜 없이 한 번씩 보이고 진행 중/종료의 합과 요약이 일치한다. 조회는 상태·인증 이력·잔액을 바꾸지 않는다.
    @Test
    void 전체_조회는_가족_범위와_원본을_보존하고_분류별_요약과_일치한다() {
        Fixture f = fixture();
        List<MissionStatus> before = storedStatuses(f);
        long historyCount = histories.count();
        long point = committedPoint(f.child());
        List<Long> allIds = List.of(f.expiredTodo(), f.retry(), f.completed(), f.pending(), f.future(), f.siblingTodo());

        for (Long actor : List.of(f.parent(), f.child(), f.sibling())) {
            assertThat(ids(actor, NO_DATE, MissionListView.ALL)).containsExactlyElementsOf(allIds);
            assertThat(ids(actor, NO_DATE, MissionListView.IN_PROGRESS))
                .containsExactly(f.pending(), f.future(), f.siblingTodo());
            assertThat(ids(actor, NO_DATE, MissionListView.ENDED))
                .containsExactly(f.expiredTodo(), f.retry(), f.completed());
            for (MissionListView view : MissionListView.values()) {
                List<MissionResponse> list = service.listMissions(actor, NO_DATE, view);
                long completed = list.stream().filter(m -> m.status() == MissionStatus.COMPLETED).count();
                assertThat(service.getMissionSummary(actor, NO_DATE, view))
                    .isEqualTo(new MissionSummaryResponse(list.size(), completed, list.size() - completed));
            }
        }
        // 기존 무필터 목록은 PROPOSED를 포함하고 등록 반려만 제외한다. 새 view는 둘 다 제외한다.
        assertThat(ids(f.child(), NO_DATE, null)).contains(f.proposal()).doesNotContain(f.proposalRejected());
        MissionSearchRequest proposals = new MissionSearchRequest(null, List.of(MissionStatus.PROPOSAL_REJECTED));
        assertThat(ids(f.parent(), proposals, null)).containsExactly(f.proposalRejected());
        assertThat(ids(f.parent(), proposals, MissionListView.ALL)).isEmpty();
        assertThat(ids(f.parent(), new MissionSearchRequest(TODAY, null), MissionListView.ALL))
            .containsExactly(f.siblingTodo());
        assertThat(ids(f.parent(), new MissionSearchRequest(TODAY.minusDays(1), List.of(MissionStatus.TODO)),
            MissionListView.ENDED)).containsExactly(f.expiredTodo());
        assertThat(storedStatuses(f)).containsExactlyElementsOf(before);
        assertThat(histories.count()).isEqualTo(historyCount);
        assertThat(committedPoint(f.child())).isEqualTo(point);

        Fixture other = fixture();
        assertThat(ids(other.parent(), NO_DATE, MissionListView.ALL)).doesNotContainAnyElementsOf(allIds);
        assertThat(service.getMission(f.sibling(), f.expiredTodo()).missionId()).isEqualTo(f.expiredTodo());
        assertThatThrownBy(() -> service.getMission(other.parent(), f.expiredTodo()))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MISSION_NOT_FOUND));
        Long outsider = userRepository.save(User.create("합성 미가입자")).getId();
        assertThatThrownBy(() -> service.listMissions(outsider, NO_DATE, MissionListView.ALL))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FAMILY_NOT_FOUND));
    }

    // 인증·재도전 이력이 여러 번 있어도 한 번씩 반환한다. 마감 뒤 승인 대기를 반려하면 저장 상태는 REJECTED, 화면은 종료다.
    @Test
    void 반복_인증은_중복되지_않고_기한_후_반려는_종료로_이동한다() {
        Fixture f = fixture();
        assertThat(service.listCompletionRequests(f.parent(), NO_DATE)).extracting(MissionResponse::missionId)
            .containsExactly(f.pending(), f.retry());
        assertThat(ids(f.parent(), NO_DATE, MissionListView.IN_PROGRESS)).contains(f.pending()).doesNotContain(f.retry());

        service.decideCompletion(f.parent(), f.pending(), new MissionDecisionRequest(false, "합성 재촬영 요청"));

        assertThat(ids(f.parent(), NO_DATE, MissionListView.IN_PROGRESS)).doesNotContain(f.pending());
        assertThat(ids(f.parent(), NO_DATE, MissionListView.ENDED))
            .containsExactly(f.expiredTodo(), f.retry(), f.completed(), f.pending());
        assertThat(service.getMissionSummary(f.parent(), NO_DATE, MissionListView.ENDED))
            .isEqualTo(new MissionSummaryResponse(4, 1, 3));
        assertThat(missions.findById(f.pending()).orElseThrow().getStatus()).isEqualTo(MissionStatus.REJECTED);
        assertThat(committedPoint(f.child())).isZero();
    }

    // 커밋된 NULL 기간을 실제 서비스 readOnly 경계로 조회하고, 독립 JDBC 스냅샷의 ID·양 경계·상태를 보존한다.
    @Test
    void 불완전한_기간은_정상_미션의_목록과_요약을_깨뜨리지_않는다() {
        Fixture f = fixture();
        try {
            List<Long> incomplete = newTransaction().execute(tx -> {
                Mission noStart = save(f.family(), f.parent(), f.child(), TODAY, TODAY);
                ReflectionTestUtils.setField(noStart, "startAt", null);
                Mission noEnd = save(f.family(), f.parent(), f.child(), TODAY, TODAY);
                ReflectionTestUtils.setField(noEnd, "endAt", null);
                Mission neither = save(f.family(), f.parent(), f.child(), TODAY, TODAY);
                ReflectionTestUtils.setField(neither, "startAt", null);
                ReflectionTestUtils.setField(neither, "endAt", null);
                Mission proposal = missions.save(Mission.propose(f.family(), f.child(), "합성 기간 누락 제안", null, TODAY, TODAY, 0));
                ReflectionTestUtils.setField(proposal, "endAt", null);
                Mission rejected = missions.save(Mission.propose(f.family(), f.child(), "합성 기간 누락 반려", null, TODAY, TODAY, 0));
                rejected.rejectRegistration();
                ReflectionTestUtils.setField(rejected, "endAt", null);
                return List.of(noStart.getId(), noEnd.getId(), neither.getId(), proposal.getId(), rejected.getId());
            });
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(AopUtils.isAopProxy(service)).isTrue();
            Map<Long, MissionPeriodSnapshot> before = snapshotPeriods(incomplete);
            assertThat(before.keySet()).containsExactlyInAnyOrderElementsOf(incomplete);
            for (Long actor : List.of(f.parent(), f.child(), f.sibling())) {
                for (MissionListView view : new MissionListView[]{null, MissionListView.ALL, MissionListView.IN_PROGRESS, MissionListView.ENDED}) {
                    List<Long> list = ids(actor, NO_DATE, view);
                    assertThat(list).doesNotContainAnyElementsOf(incomplete);
                    assertThat(list).hasSize(view == null ? 7 : view == MissionListView.ALL ? 6 : 3);
                    assertThat(service.getMissionSummary(actor, NO_DATE, view).total())
                        .isEqualTo(view == null || view == MissionListView.ALL ? 6 : 3);
                }
            }
            MissionSearchRequest datedTodos = new MissionSearchRequest(TODAY, List.of(MissionStatus.TODO));
            assertThat(ids(f.parent(), datedTodos, null)).containsExactly(f.siblingTodo());
            assertThat(service.getMissionSummary(f.parent(), datedTodos, null))
                .isEqualTo(new MissionSummaryResponse(1, 0, 1));
            assertThat(ids(f.parent(), new MissionSearchRequest(null, List.of(MissionStatus.TODO)), MissionListView.ALL))
                .containsExactly(f.expiredTodo(), f.future(), f.siblingTodo());
            for (MissionStatus status : List.of(MissionStatus.PROPOSED, MissionStatus.PROPOSAL_REJECTED)) {
                MissionSearchRequest proposals = new MissionSearchRequest(null, List.of(status));
                assertThat(ids(f.parent(), proposals, null))
                    .containsExactly(status == MissionStatus.PROPOSED ? f.proposal() : f.proposalRejected());
                assertThat(service.getMissionSummary(f.parent(), proposals, null))
                    .isEqualTo(new MissionSummaryResponse(1, 0, 1));
                assertThat(ids(f.parent(), proposals, MissionListView.ALL)).isEmpty();
                assertThat(service.getMissionSummary(f.parent(), proposals, MissionListView.ALL).total()).isZero();
            }
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            Map<Long, MissionPeriodSnapshot> after = snapshotPeriods(incomplete);
            assertThat(after.keySet()).containsExactlyInAnyOrderElementsOf(incomplete);
            assertThat(after).containsExactlyInAnyOrderEntriesOf(before);
        } finally {
            deleteFixture(f);
        }
    }

    private Map<Long, MissionPeriodSnapshot> snapshotPeriods(List<Long> missionIds) {
        return new NamedParameterJdbcTemplate(dataSource).query(
                "select id, start_at, end_at, status from mission where id in (:ids)", Map.of("ids", missionIds),
                (row, index) -> new MissionPeriodSnapshot(row.getLong("id"), row.getObject("start_at", LocalDateTime.class),
                    row.getObject("end_at", LocalDateTime.class), MissionStatus.valueOf(row.getString("status"))))
            .stream().collect(Collectors.toUnmodifiableMap(MissionPeriodSnapshot::id, snapshot -> snapshot));
    }

    private void deleteFixture(Fixture fixture) {
        NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(dataSource);
        Map<String, Object> parameters = Map.of("familyId", fixture.family(),
            "userIds", List.of(fixture.parent(), fixture.child(), fixture.sibling()));
        newTransaction().executeWithoutResult(tx -> {
            jdbc.update("delete from mission_hist where mission_id in (select id from mission where family_id = :familyId)", parameters);
            jdbc.update("delete from mission where family_id = :familyId", parameters);
            jdbc.update("delete from family_member where family_id = :familyId", parameters);
            jdbc.update("delete from family where id = :familyId", parameters);
            jdbc.update("delete from users where id in (:userIds)", parameters);
        });
    }

    private List<Long> ids(Long userId, MissionSearchRequest request, MissionListView view) {
        return service.listMissions(userId, request, view).stream().map(MissionResponse::missionId).toList();
    }

    private List<MissionStatus> storedStatuses(Fixture f) {
        return missions.findAllForList(f.family(), List.of(MissionStatus.values()), null).stream().map(Mission::getStatus).toList();
    }

    private Fixture fixture() {
        return newTransaction().execute(tx -> {
            Long family = familyRepository.save(Family.create()).getId();
            Long parent = userRepository.save(User.create("합성 부모")).getId();
            Long child = userRepository.save(User.createChild("합성 자녀", null)).getId();
            Long sibling = userRepository.save(User.createChild("합성 형제", null)).getId();
            familyMemberRepository.save(FamilyMember.create(family, parent, FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(family, child, FamilyRole.CHILD));
            familyMemberRepository.save(FamilyMember.create(family, sibling, FamilyRole.CHILD));
            Mission todo = save(family, parent, child, TODAY.minusDays(2), TODAY.minusDays(1));
            Mission retry = save(family, parent, child, TODAY.minusDays(2), TODAY.minusDays(1));
            repeatedCompletion(retry);
            retry.rejectCompletion();
            Mission completed = save(family, parent, child, TODAY.minusDays(2), TODAY.minusDays(1));
            completed.requestCompletion();
            completed.approveCompletion();
            Mission pending = save(family, parent, child, TODAY.minusDays(2), TODAY.minusDays(1));
            repeatedCompletion(pending);
            Mission future = save(family, parent, child, TODAY.plusDays(1), TODAY.plusDays(2));
            Mission siblingTodo = save(family, parent, sibling, TODAY, TODAY);
            Mission proposal = missions.save(Mission.propose(family, child, "합성 제안", null, TODAY, TODAY, 0));
            Mission rejected = missions.save(Mission.propose(family, child, "합성 등록 반려", null, TODAY, TODAY, 0));
            rejected.rejectRegistration();
            return new Fixture(family, parent, child, sibling, todo.getId(), retry.getId(), completed.getId(),
                pending.getId(), future.getId(), siblingTodo.getId(), proposal.getId(), rejected.getId());
        });
    }

    private Mission save(Long family, Long parent, Long child, LocalDate start, LocalDate end) {
        return missions.save(Mission.create(family, parent, child, "합성 미션", null, start, end, 0));
    }

    private void repeatedCompletion(Mission mission) {
        mission.requestCompletion();
        histories.save(MissionHistory.create(mission.getId(), mission.getAssignedChildId(), MissionActionType.COMPLETION_REQUESTED, null, null));
        mission.rejectCompletion();
        mission.requestCompletion();
        histories.save(MissionHistory.create(mission.getId(), mission.getAssignedChildId(), MissionActionType.COMPLETION_RETRIED, null, null));
    }

    private record MissionPeriodSnapshot(Long id, LocalDateTime startAt, LocalDateTime endAt, MissionStatus status) {
    }

    private record Fixture(Long family, Long parent, Long child, Long sibling, Long expiredTodo, Long retry,
                           Long completed, Long pending, Long future, Long siblingTodo, Long proposal, Long proposalRejected) {
    }
}
