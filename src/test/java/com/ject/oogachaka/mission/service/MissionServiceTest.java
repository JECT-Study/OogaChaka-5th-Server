package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import com.ject.oogachaka.mission.dto.MissionUserResponse;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.event.MissionCompletionApprovedEvent;
import com.ject.oogachaka.mission.event.MissionCompletionRejectedEvent;
import com.ject.oogachaka.mission.event.MissionCompletionRequestedEvent;
import com.ject.oogachaka.mission.event.MissionCreatedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationApprovedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationRejectedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationRequestedEvent;
import com.ject.oogachaka.mission.repository.MissionHistoryRepository;
import com.ject.oogachaka.mission.repository.MissionRepository;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 미션 권한, 상태 변경에 수반되는 이력·보상·이벤트와 가족별 조회를 검증한다.
 * DB 접근은 리포지토리 목으로 대체하고, 사용자·가족 서비스와 이벤트 발행기도 목으로 대체한다.
 */
@ExtendWith(MockitoExtension.class)
class MissionServiceTest {

    private static final Long FAMILY = 5L;
    private static final Long PARENT = 7L;
    private static final Long CHILD = 8L;
    private static final Long MISSION = 10L;
    private static final LocalDate DATE = LocalDate.of(2026, 11, 22);
    private static final MissionCreateRequest REQUEST = new MissionCreateRequest("책 읽기", null, DATE, DATE, 30L);
    private static final MissionDecisionRequest APPROVAL = new MissionDecisionRequest(true, null);
    private static final MissionCompletionRequest PROOF = new MissionCompletionRequest("book.jpg", "다 읽었어요");

    @Mock
    private MissionRepository missionRepository;
    @Mock
    private MissionHistoryRepository historyRepository;
    @Mock
    private FamilyService familyService;
    @Mock
    private UserService userService;
    @Mock
    private ApplicationEventPublisher events;

    @InjectMocks
    private MissionService service;

    // 부모가 만들면 같은 가족의 첫 자녀에게 TODO로 배정하고 부모의 생성 이력과 자녀 대상 이벤트를 남긴다.
    @Test
    void 부모가_만들면_첫_자녀에게_배정한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        when(familyService.listChildUserIds(FAMILY)).thenReturn(List.of(CHILD, 9L));
        stubMissionSave();

        assertThat(service.createMission(PARENT, REQUEST).status()).isEqualTo(MissionStatus.TODO);

        Mission saved = captureSavedMission();
        assertThat(saved.getAssignedChildId()).isEqualTo(CHILD);
        assertThat(saved.getCreatedUserId()).isEqualTo(PARENT);
        assertThat(saved.getFamilyId()).isEqualTo(FAMILY);
        verifyHistory(PARENT, MissionActionType.CREATED, null, null);
        verify(events).publishEvent(new MissionCreatedEvent(MISSION, CHILD));
    }

    // 부모의 가족에 배정할 자녀가 없으면 FAMILY_CHILD_NOT_FOUND로 중단한다.
    @Test
    void 자녀가_없으면_부모가_생성할_수_없다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        when(familyService.listChildUserIds(FAMILY)).thenReturn(List.of());

        assertError(() -> service.createMission(PARENT, REQUEST), ErrorCode.FAMILY_CHILD_NOT_FOUND);
        verifyNoInteractions(missionRepository, historyRepository, events);
    }

    // 자녀가 만들면 자신을 담당자로 한 PROPOSED 미션이 되고 등록 요청 이력과 제목을 담은 이벤트를 남긴다.
    @Test
    void 자녀가_만들면_자신의_등록_요청이_된다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        stubMissionSave();

        assertThat(service.createMission(CHILD, REQUEST).status()).isEqualTo(MissionStatus.PROPOSED);

        Mission saved = captureSavedMission();
        assertThat(saved.getCreatedUserId()).isEqualTo(CHILD);
        assertThat(saved.getAssignedChildId()).isEqualTo(CHILD);
        verifyHistory(CHILD, MissionActionType.REGISTRATION_REQUESTED, null, null);
        verify(events).publishEvent(new MissionRegistrationRequestedEvent(MISSION, CHILD, REQUEST.title()));
    }

    // 부모가 등록을 반려한 뒤 요청한 자녀가 내용을 고치면 새 제목으로 다시 요청되고 부모가 승인할 수 있다.
    @Test
    void 등록_반려와_재요청을_거쳐_수정된_미션을_승인한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        stubRequester(CHILD, FamilyRole.CHILD);
        stubLockedMission(proposal(MISSION, DATE, DATE));
        MissionDecisionRequest rejection = new MissionDecisionRequest(false, "분량을 정해 주세요");
        MissionCreateRequest revised = new MissionCreateRequest("책 한 권 읽기", null, DATE, DATE.plusDays(1), 50L);

        assertThat(service.decideRegistration(PARENT, MISSION, rejection).status()).isEqualTo(MissionStatus.PROPOSAL_REJECTED);
        verifyHistory(PARENT, MissionActionType.REGISTRATION_REJECTED, rejection.message(), null);
        verify(events).publishEvent(new MissionRegistrationRejectedEvent(MISSION, CHILD));

        assertThat(service.resubmitRegistration(CHILD, MISSION, revised).status()).isEqualTo(MissionStatus.PROPOSED);
        verifyHistory(CHILD, MissionActionType.REGISTRATION_RESUBMITTED, null, null);
        verify(events).publishEvent(new MissionRegistrationRequestedEvent(MISSION, CHILD, revised.title()));

        assertThat(service.decideRegistration(PARENT, MISSION, APPROVAL).status()).isEqualTo(MissionStatus.TODO);
        verifyHistory(PARENT, MissionActionType.REGISTRATION_APPROVED, null, null);
        verify(events).publishEvent(new MissionRegistrationApprovedEvent(MISSION, CHILD, revised.title()));
    }

    // 자녀는 자기 등록 요청도 승인할 수 없고 다른 자녀의 요청을 수정하거나 대신 인증할 수도 없다.
    @Test
    void 자녀의_결정과_다른_자녀의_대리_요청을_거절한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Long otherChild = 9L;
        stubRequester(otherChild, FamilyRole.CHILD);
        Mission mission = proposal(MISSION, DATE, DATE);
        stubLockedMission(mission);

        assertError(() -> service.decideRegistration(CHILD, MISSION, APPROVAL), ErrorCode.FORBIDDEN);
        mission.rejectRegistration();
        assertError(() -> service.resubmitRegistration(otherChild, MISSION, REQUEST), ErrorCode.FORBIDDEN);
        mission.resubmitRegistration(REQUEST.title(), null, DATE, DATE, 30L);
        mission.approveRegistration();
        assertError(() -> service.requestCompletion(otherChild, MISSION, PROOF), ErrorCode.FORBIDDEN);
        verifyNoInteractions(historyRepository, events);
    }

    // 부모가 공백 사유로 등록을 반려하면 요청 상태를 유지하고 이력이나 이벤트를 남기지 않는다.
    @Test
    void 공백인_반려_사유를_거절한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = proposal(MISSION, DATE, DATE);
        stubLockedMission(mission);

        assertError(() -> service.decideRegistration(PARENT, MISSION, new MissionDecisionRequest(false, " ")),
            ErrorCode.INVALID_REQUEST);
        assertThat(mission.getStatus()).isEqualTo(MissionStatus.PROPOSED);
        verifyNoInteractions(historyRepository, events);
    }

    // 다른 가족의 미션 ID로 조회하거나 상태를 바꾸려 하면 두 경우 모두 MISSION_NOT_FOUND를 반환한다.
    @Test
    void 다른_가족의_미션은_조회하거나_변경할_수_없다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = Mission.propose(99L, 98L, REQUEST.title(), null, DATE, DATE, 30L);
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(mission));
        when(missionRepository.findForUpdateById(MISSION)).thenReturn(Optional.of(mission));

        assertError(() -> service.getMission(PARENT, MISSION), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> service.decideRegistration(PARENT, MISSION, APPROVAL), ErrorCode.MISSION_NOT_FOUND);
        verifyNoInteractions(historyRepository, events);
    }

    // 가족 구성원 ID가 없는 사용자는 가족 미션 조회 전에 FAMILY_NOT_FOUND를 받는다.
    @Test
    void 가족_미가입자는_목록을_조회할_수_없다() {
        when(userService.getUser(CHILD)).thenReturn(User.create("차카"));

        assertError(() -> service.listMissions(CHILD, DATE), ErrorCode.FAMILY_NOT_FOUND);
        verifyNoInteractions(missionRepository);
    }

    // 첫 인증과 반려 후 재도전은 서로 다른 행동으로 기록되고 반려 사유와 재도전 사진·메시지가 보존된다.
    @Test
    void 첫_인증과_반려_후_재도전을_구분한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        stubRequester(CHILD, FamilyRole.CHILD);
        stubLockedMission(todoMission(MISSION));
        MissionCompletionRequest retry = new MissionCompletionRequest("retry.jpg", "다시 찍었어요");
        MissionDecisionRequest rejection = new MissionDecisionRequest(false, "사진을 다시 찍어 주세요");

        service.requestCompletion(CHILD, MISSION, PROOF);
        verifyHistory(CHILD, MissionActionType.COMPLETION_REQUESTED, PROOF.message(), PROOF.imageUrl());
        assertThat(service.decideCompletion(PARENT, MISSION, rejection).status()).isEqualTo(MissionStatus.REJECTED);
        verifyHistory(PARENT, MissionActionType.COMPLETION_REJECTED, rejection.message(), null);
        verify(events).publishEvent(new MissionCompletionRejectedEvent(MISSION, CHILD));
        verify(userService, never()).addPoint(anyLong(), anyLong());

        assertThat(service.requestCompletion(CHILD, MISSION, retry).status()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        verifyHistory(CHILD, MissionActionType.COMPLETION_RETRIED, retry.message(), retry.imageUrl());
        verify(events, times(2)).publishEvent(new MissionCompletionRequestedEvent(MISSION, CHILD, REQUEST.title()));
    }

    // 인증을 승인하면 자녀에게 보상을 지급하고, 완료된 미션에 다시 승인 요청이 들어와도 중복 지급하지 않는다.
    @Test
    void 인증_승인_보상은_한_번만_지급한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = todoMission(MISSION);
        mission.requestCompletion();
        stubLockedMission(mission);

        assertThat(service.decideCompletion(PARENT, MISSION, APPROVAL).status()).isEqualTo(MissionStatus.COMPLETED);
        assertError(() -> service.decideCompletion(PARENT, MISSION, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);

        verify(userService).addPoint(CHILD, 30L);
        verifyHistory(PARENT, MissionActionType.COMPLETION_APPROVED, null, null);
        verify(events).publishEvent(new MissionCompletionApprovedEvent(MISSION, CHILD));
    }

    // 같은 날짜의 목록에는 등록 대기 건이 포함되지만 요약은 등록된 미션만 완료·미완료로 집계한다.
    @Test
    void 날짜별_목록과_요약은_등록_대기_상태를_구분한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission completed = todoMission(12L);
        completed.requestCompletion();
        completed.approveCompletion();
        when(missionRepository.findAllOnDate(FAMILY, Set.of(MissionStatus.TODO, MissionStatus.VERIFICATION_REQUESTED,
            MissionStatus.REJECTED, MissionStatus.COMPLETED), DATE.atStartOfDay()))
            .thenReturn(List.of(todoMission(MISSION), completed));

        when(missionRepository.findAllOnDate(FAMILY, Set.of(MissionStatus.PROPOSED, MissionStatus.TODO,
            MissionStatus.VERIFICATION_REQUESTED, MissionStatus.REJECTED, MissionStatus.COMPLETED), DATE.atStartOfDay()))
            .thenReturn(List.of(todoMission(MISSION), proposal(11L, DATE, DATE), completed));

        assertThat(service.listMissions(CHILD, DATE)).extracting(MissionResponse::missionId)
            .containsExactly(MISSION, 11L, 12L);
        assertThat(service.getMissionSummary(CHILD, DATE)).isEqualTo(new MissionSummaryResponse(2, 1, 1));
    }

    // 인증 목록은 이미 처리한 미션을 포함하고 미션 조회 순서가 달라도 마지막 인증 요청이 최근인 순서를 유지한다.
    @Test
    void 인증_목록은_마지막_인증_요청순으로_반환한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission older = todoMission(20L);
        older.requestCompletion();
        Mission newer = todoMission(10L);
        newer.requestCompletion();
        newer.approveCompletion();
        List<Long> ids = List.of(10L, 20L);
        when(historyRepository.findMissionIdsByLatestAction(FAMILY,
            Set.of(MissionActionType.COMPLETION_RETRIED, MissionActionType.COMPLETION_REQUESTED))).thenReturn(ids);
        when(missionRepository.findAllById(ids)).thenReturn(List.of(older, newer));

        assertThat(service.listCompletionRequests(PARENT)).extracting(MissionResponse::missionId).containsExactly(10L, 20L);
    }

    // 날짜 없는 등록 요청 목록에는 처리한 미션도 포함하고 날짜를 주면 시작일·종료일을 포함한 승인 대기 건만 남는다.
    @Test
    void 날짜를_지정하면_기간_내_등록_대기_건만_반환한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission approved = proposal(4L, DATE, DATE);
        approved.approveRegistration();
        List<Long> ids = List.of(4L, 3L, 2L, 1L, 5L);
        when(historyRepository.findMissionIdsByLatestAction(FAMILY,
            Set.of(MissionActionType.REGISTRATION_RESUBMITTED, MissionActionType.REGISTRATION_REQUESTED))).thenReturn(ids);
        when(missionRepository.findAllById(ids)).thenReturn(List.of(proposal(1L, DATE.minusDays(1), DATE),
            proposal(2L, DATE.plusDays(1), DATE.plusDays(2)), proposal(3L, DATE, DATE.plusDays(1)), approved,
            proposal(5L, DATE.minusDays(2), DATE.minusDays(1))));

        assertThat(service.listRegistrationRequests(CHILD, null)).extracting(MissionResponse::missionId)
            .containsExactlyElementsOf(ids);
        assertThat(service.listRegistrationRequests(CHILD, DATE)).extracting(MissionResponse::missionId)
            .containsExactly(3L, 1L);
    }

    // 등록 반려와 인증 반려 뒤 재도전한 미션은 마지막 인증의 사진·메시지·시각과 마지막 반려 사유를 함께 보여준다.
    @Test
    void 상세는_최근_인증과_최근_반려를_각각_고른다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission mission = proposal(MISSION, DATE, DATE);
        mission.approveRegistration();
        mission.requestCompletion();
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(mission));
        when(userService.listUsers(any())).thenReturn(List.of(user(CHILD, "차카")));
        MissionHistory retry = MissionHistory.create(MISSION, CHILD, MissionActionType.COMPLETION_RETRIED, "두 번째", "new.jpg");
        ReflectionTestUtils.setField(retry, "createdAt", DATE.atTime(15, 0));
        when(historyRepository.findAllByMissionIdOrderByIdAsc(MISSION)).thenReturn(List.of(
            MissionHistory.create(MISSION, PARENT, MissionActionType.REGISTRATION_REJECTED, "내용 보완", null),
            MissionHistory.create(MISSION, CHILD, MissionActionType.COMPLETION_REQUESTED, "첫 번째", "old.jpg"),
            MissionHistory.create(MISSION, PARENT, MissionActionType.COMPLETION_REJECTED, "사진 보완", null), retry));

        MissionDetailResponse detail = service.getMission(CHILD, MISSION);

        assertThat(detail.completionImageUrl()).isEqualTo("new.jpg");
        assertThat(detail.completionMessage()).isEqualTo("두 번째");
        assertThat(detail.completionRequestedAt()).isEqualTo(DATE.atTime(15, 0));
        assertThat(detail.rejectionReason()).isEqualTo("사진 보완");
        assertThat(detail.createdBy()).isEqualTo(new MissionUserResponse(CHILD, "차카", FamilyRole.CHILD));
        assertThat(detail.assignedChild()).isEqualTo(detail.createdBy());
    }

    // 이력의 행동자는 사용자 조회 순서와 관계없이 ID로 닉네임을 맞추고 각 행동의 역할을 표시한다.
    @Test
    void 이력순으로_행동자의_닉네임과_역할을_연결한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(todoMission(MISSION)));
        when(historyRepository.findAllByMissionIdOrderByIdAsc(MISSION)).thenReturn(List.of(
            MissionHistory.create(MISSION, PARENT, MissionActionType.CREATED, null, null),
            MissionHistory.create(MISSION, CHILD, MissionActionType.COMPLETION_REQUESTED, null, "book.jpg")));
        when(userService.listUsers(List.of(PARENT, CHILD))).thenReturn(List.of(user(CHILD, "차카"), user(PARENT, "우가")));

        assertThat(service.listMissionHistories(CHILD, MISSION)).extracting(MissionHistoryResponse::actor)
            .containsExactly(new MissionUserResponse(PARENT, "우가", FamilyRole.PARENT),
                new MissionUserResponse(CHILD, "차카", FamilyRole.CHILD));
    }

    private void stubRequester(Long userId, FamilyRole role) {
        Long memberId = userId + 100;
        User requester = user(userId, "요청자");
        requester.joinFamily(memberId);
        when(userService.getUser(userId)).thenReturn(requester);
        when(familyService.findFamilyId(memberId)).thenReturn(Optional.of(FAMILY));
        when(familyService.findFamilyRole(memberId)).thenReturn(Optional.of(role));
    }

    private User user(Long id, String nickname) {
        User user = User.create(nickname);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private Mission proposal(Long id, LocalDate start, LocalDate end) {
        Mission mission = Mission.propose(FAMILY, CHILD, REQUEST.title(), null, start, end, 30L);
        ReflectionTestUtils.setField(mission, "id", id);
        return mission;
    }

    private Mission todoMission(Long id) {
        Mission mission = Mission.create(FAMILY, PARENT, CHILD, REQUEST.title(), null, DATE, DATE, 30L);
        ReflectionTestUtils.setField(mission, "id", id);
        return mission;
    }

    private void stubLockedMission(Mission mission) {
        when(missionRepository.findForUpdateById(mission.getId())).thenReturn(Optional.of(mission));
    }

    private void stubMissionSave() {
        when(missionRepository.save(any(Mission.class))).thenAnswer(invocation -> {
            Mission mission = invocation.getArgument(0);
            ReflectionTestUtils.setField(mission, "id", MISSION);
            return mission;
        });
    }

    private Mission captureSavedMission() {
        ArgumentCaptor<Mission> captor = ArgumentCaptor.forClass(Mission.class);
        verify(missionRepository).save(captor.capture());
        return captor.getValue();
    }

    private void verifyHistory(Long actor, MissionActionType action, String message, String imageUrl) {
        verify(historyRepository).save(argThat(history -> history.getActionType() == action
            && MISSION.equals(history.getMissionId()) && actor.equals(history.getActorUserId())
            && Objects.equals(message, history.getMessage()) && Objects.equals(imageUrl, history.getImageUrl())));
    }

    private void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
    }
}
