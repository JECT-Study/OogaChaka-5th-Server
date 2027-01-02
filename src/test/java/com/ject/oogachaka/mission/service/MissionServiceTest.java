package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.character.service.CharacterService;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.config.TimeConfig;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCompletionUploadRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSearchRequest;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import com.ject.oogachaka.mission.dto.MissionUserResponse;
import com.ject.oogachaka.mission.dto.MissionUpdateRequest;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionListView;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.event.MissionEvent;
import com.ject.oogachaka.mission.repository.MissionHistoryRepository;
import com.ject.oogachaka.mission.repository.MissionRepository;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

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
    private static final String TITLE = "책 읽기";
    private static final LocalDate DATE = LocalDate.of(2026, 11, 22);
    private static final MissionCreateRequest REQUEST = new MissionCreateRequest(TITLE, null, DATE, 100L, CHILD);
    private static final MissionDecisionRequest APPROVAL = new MissionDecisionRequest(true, null);
    private static final MissionCompletionRequest PROOF = new MissionCompletionRequest("book.jpg", "다 읽었어요");
    // 운영 TimeConfig의 시계로 한국 날짜는 DATE 0시 30분, UTC 날짜는 전날이다.
    private static final Clock KST_DAY_START_CLOCK = Clock.fixed(
        Instant.parse("2026-11-21T15:30:00Z"), new TimeConfig().clock().getZone());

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
    @Mock
    private ImageService imageService;

    @Mock
    private PointService pointService;
    @Mock
    private CharacterService characterService;

    private MissionService service;

    @BeforeEach
    void setUp() {
        service = new MissionService(missionRepository, historyRepository, userService, familyService, events,
            KST_DAY_START_CLOCK, imageService, pointService, characterService);
    }

    // 부모가 고른 같은 가족의 자녀에게 TODO로 배정하고 부모의 생성 이력과 이벤트를 남긴다.
    // UTC 15시 전후에 한국 날짜가 바뀌는 경계에서도 시작일은 한국 날짜다.
    @ParameterizedTest
    @CsvSource({"2026-11-21T14:59:59Z, 2026-11-21", "2026-11-21T15:00:00Z, 2026-11-22"})
    void 부모가_만들면_한국_날짜로_고른_자녀에게_배정한다(Instant instant, LocalDate expectedStartDate) {
        service = new MissionService(missionRepository, historyRepository, userService, familyService, events,
            Clock.fixed(instant, new TimeConfig().clock().getZone()), imageService, pointService, characterService);
        stubRequester(PARENT, FamilyRole.PARENT);
        when(familyService.listUserIds(FAMILY, FamilyRole.CHILD)).thenReturn(List.of(CHILD));
        stubMissionSave();

        assertThat(service.createMission(PARENT, REQUEST).status()).isEqualTo(MissionStatus.TODO);

        Mission saved = captureSavedMission();
        assertThat(saved.getAssignedChildId()).isEqualTo(CHILD);
        assertThat(saved.getCreatedUserId()).isEqualTo(PARENT);
        assertThat(saved.getFamilyId()).isEqualTo(FAMILY);
        assertThat(saved.getCategory()).isEqualTo(com.ject.oogachaka.mission.enums.MissionCategory.OTHER);
        assertThat(saved.getDifficulty()).isEqualTo(com.ject.oogachaka.mission.enums.MissionDifficulty.LOW);
        assertThat(saved.getRewardPoint()).isEqualTo(100);
        assertThat(saved.getAssignedParentId()).isEqualTo(PARENT);
        assertThat(saved.getStartDate()).isEqualTo(expectedStartDate);
        verifyHistory(PARENT, MissionActionType.CREATED, null, null);
        verifyEvent(MissionActionType.CREATED, TITLE);
    }

    // 부모가 담당 자녀를 빠뜨리거나 같은 가족의 자녀가 아닌 사용자를 고르면 INVALID_REQUEST로 거절하고 아무것도 남기지 않는다.
    @Test
    void 부모는_같은_가족의_자녀에게만_미션을_줄_수_있다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        when(familyService.listUserIds(FAMILY, FamilyRole.CHILD)).thenReturn(List.of(CHILD));

        assertError(() -> service.createMission(PARENT, new MissionCreateRequest(TITLE, null, DATE, 100L, 99L)),
            ErrorCode.INVALID_REQUEST);
        assertError(() -> service.createMission(PARENT, new MissionCreateRequest(TITLE, null, DATE, 100L, null)),
            ErrorCode.INVALID_REQUEST);
        verifyNoInteractions(missionRepository, historyRepository, events);
    }

    // 자녀가 만들면 자신을 담당자로 한 PROPOSED 미션이 되고 등록 요청 이력과 이벤트를 남긴다.
    @Test
    void 자녀가_만들면_자신의_등록_요청이_된다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        stubMissionSave();

        MissionCreateRequest request = new MissionCreateRequest(TITLE, null, DATE, 100L, 99L);
        assertThat(service.createMission(CHILD, request).status()).isEqualTo(MissionStatus.PROPOSED);

        Mission saved = captureSavedMission();
        assertThat(saved.getCreatedUserId()).isEqualTo(CHILD);
        assertThat(saved.getAssignedChildId()).isEqualTo(CHILD);
        verifyHistory(CHILD, MissionActionType.REGISTRATION_REQUESTED, null, null);
        verifyEvent(MissionActionType.REGISTRATION_REQUESTED, TITLE);
    }

    // 부모가 등록을 반려한 뒤 요청한 자녀가 내용을 고치면 새 제목으로 다시 요청되고 부모가 승인할 수 있다.
    @Test
    void 등록_반려와_재요청을_거쳐_수정된_미션을_승인한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        stubRequester(CHILD, FamilyRole.CHILD);
        stubLockedMission(proposal(MISSION, DATE, DATE));
        MissionDecisionRequest rejection = new MissionDecisionRequest(false, "분량을 정해 주세요");
        MissionCreateRequest revised = new MissionCreateRequest("책 한 권 읽기", null, DATE.plusDays(1), 300L, null,
            null, com.ject.oogachaka.mission.enums.MissionDifficulty.MEDIUM);

        assertThat(service.decideRegistration(PARENT, MISSION, rejection).status()).isEqualTo(MissionStatus.PROPOSAL_REJECTED);
        verifyHistory(PARENT, MissionActionType.REGISTRATION_REJECTED, rejection.message(), null);
        verifyEvent(MissionActionType.REGISTRATION_REJECTED, TITLE);

        assertThat(service.resubmitRegistration(CHILD, MISSION, revised).status()).isEqualTo(MissionStatus.PROPOSED);
        verifyHistory(CHILD, MissionActionType.REGISTRATION_RESUBMITTED, null, null);
        verifyEvent(MissionActionType.REGISTRATION_RESUBMITTED, revised.title());

        assertThat(service.decideRegistration(PARENT, MISSION, APPROVAL).status()).isEqualTo(MissionStatus.TODO);
        verifyHistory(PARENT, MissionActionType.REGISTRATION_APPROVED, null, null);
        verifyEvent(MissionActionType.REGISTRATION_APPROVED, revised.title());
    }

    // 자녀는 자기 등록 요청을 승인할 수 없고, 부모는 자녀 대신 등록을 재요청하거나 완료 인증을 보낼 수 없다.
    @Test
    void 자녀의_결정과_부모의_대리_요청을_거절한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = proposal(MISSION, DATE, DATE);
        stubLockedMission(mission);

        assertError(() -> service.decideRegistration(CHILD, MISSION, APPROVAL), ErrorCode.FORBIDDEN);
        mission.rejectRegistration();
        assertError(() -> service.resubmitRegistration(PARENT, MISSION, REQUEST), ErrorCode.FORBIDDEN);
        mission.resubmitRegistration(TITLE, null, DATE, DATE, null, null, 30L);
        mission.approveRegistration(DATE, PARENT, null);
        assertError(() -> service.requestCompletion(PARENT, MISSION, PROOF), ErrorCode.FORBIDDEN);
        verifyNoInteractions(historyRepository, events, pointService, characterService);
    }

    // 두 부모 결정 모두 가족 소속 → 부모 역할 → 반려 사유 순으로 거절하며 미션을 잠그거나 보상·이력·이벤트를 남기지 않는다.
    @Test
    void 부모_결정의_가족_역할_사유_검사가_잠금보다_먼저다() {
        MissionDecisionRequest rejection = new MissionDecisionRequest(false, null);
        when(familyService.getFamilyMemberByUserId(PARENT)).thenThrow(new BusinessException(ErrorCode.FAMILY_NOT_FOUND));
        assertParentDecisionErrors(PARENT, rejection, ErrorCode.FAMILY_NOT_FOUND);

        stubRequester(CHILD, FamilyRole.CHILD);
        assertParentDecisionErrors(CHILD, rejection, ErrorCode.FORBIDDEN);

        doReturn(FamilyMember.create(FAMILY, PARENT, FamilyRole.PARENT))
            .when(familyService).getFamilyMemberByUserId(PARENT);
        assertParentDecisionErrors(PARENT, rejection, ErrorCode.INVALID_REQUEST);
        assertParentDecisionErrors(PARENT, new MissionDecisionRequest(false, " \t"), ErrorCode.INVALID_REQUEST);
        verifyNoInteractions(missionRepository, historyRepository, events, userService, pointService, characterService);
    }

    // 다른 가족의 미션 ID로 조회하거나 상태를 바꾸려 하면 두 경우 모두 MISSION_NOT_FOUND를 반환한다.
    @Test
    void 다른_가족의_미션은_조회하거나_변경할_수_없다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = Mission.propose(99L, 98L, TITLE, null, DATE, DATE, 30L);
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(mission));
        when(missionRepository.findForUpdateById(MISSION)).thenReturn(Optional.of(mission));

        assertError(() -> service.getMission(PARENT, MISSION), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> service.decideRegistration(PARENT, MISSION, APPROVAL), ErrorCode.MISSION_NOT_FOUND);
        verifyNoInteractions(historyRepository, events, pointService, characterService);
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
        verifyEvent(MissionActionType.COMPLETION_REQUESTED, TITLE);

        assertThat(service.decideCompletion(PARENT, MISSION, rejection).status()).isEqualTo(MissionStatus.REJECTED);
        verifyHistory(PARENT, MissionActionType.COMPLETION_REJECTED, rejection.message(), null);
        verifyEvent(MissionActionType.COMPLETION_REJECTED, TITLE);
        verifyNoInteractions(pointService, characterService);

        assertThat(service.requestCompletion(CHILD, MISSION, retry).status()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        verifyHistory(CHILD, MissionActionType.COMPLETION_RETRIED, retry.message(), retry.imageUrl());
        verifyEvent(MissionActionType.COMPLETION_RETRIED, TITLE);
    }

    // 업로드 서비스가 돌려준 사진 ID는 공용 이력·이벤트 경로에서도 보존된다(파일 저장 자체는 목 객체).
    @Test
    void 파일_인증은_사진_ID와_완료_요청_이벤트를_함께_남긴다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        stubLockedMission(todoMission(MISSION));
        MultipartFile file = mock(MultipartFile.class);
        String imageId = "27d127da-e7a9-4f33-a285-e1975894fa03";
        when(imageService.store(CHILD, file)).thenReturn(imageId);

        service.requestCompletion(CHILD, MISSION, new MissionCompletionUploadRequest("완료했어요"), file);

        var history = ArgumentCaptor.forClass(MissionHistory.class);
        verify(historyRepository).save(history.capture());
        assertThat(history.getValue().getImageId()).isEqualTo(imageId);
        verifyEvent(MissionActionType.COMPLETION_REQUESTED, TITLE);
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

        verify(pointService).earn(CHILD, 30L, PointReason.TASK_REWARD, PointReferenceType.TASK, MISSION);
        verify(characterService).grantMissionExp(CHILD);
        verifyHistory(PARENT, MissionActionType.COMPLETION_APPROVED, null, null);
        verifyEvent(MissionActionType.COMPLETION_APPROVED, TITLE);
        var order = inOrder(familyService, missionRepository, pointService, characterService, historyRepository, events);
        order.verify(familyService).getFamilyMemberByUserId(PARENT);
        order.verify(missionRepository).findForUpdateById(MISSION);
        order.verify(pointService).earn(CHILD, 30L, PointReason.TASK_REWARD, PointReferenceType.TASK, MISSION);
        verify(characterService).grantMissionExp(CHILD);
        order.verify(historyRepository).save(any(MissionHistory.class));
        order.verify(events).publishEvent(any(MissionEvent.class));
    }

    // 0점 미션은 양수만 받는 포인트 원장을 쓰지 않고, 완료 경험치는 정상 지급한다.
    @Test
    void 영점_미션도_완료_경험치를_지급한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = Mission.create(FAMILY, PARENT, CHILD, TITLE, null, DATE, DATE, 0L);
        ReflectionTestUtils.setField(mission, "id", MISSION);
        mission.requestCompletion();
        stubLockedMission(mission);

        assertThat(service.decideCompletion(PARENT, MISSION, APPROVAL).status()).isEqualTo(MissionStatus.COMPLETED);

        verifyNoInteractions(pointService);
        verify(characterService).grantMissionExp(CHILD);
        verifyHistory(PARENT, MissionActionType.COMPLETION_APPROVED, null, null);
        verifyEvent(MissionActionType.COMPLETION_APPROVED, TITLE);
    }

    // 같은 날짜의 목록에는 등록 대기 건이 포함되지만 요약은 등록된 미션만 완료·미완료로 집계한다.
    @Test
    void 날짜별_목록과_요약은_등록_대기_상태를_구분한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission completed = todoMission(12L);
        completed.requestCompletion();
        completed.approveCompletion();
        when(missionRepository.findAllForList(FAMILY, Set.of(MissionStatus.TODO, MissionStatus.VERIFICATION_REQUESTED,
            MissionStatus.REJECTED, MissionStatus.COMPLETED), DATE.atStartOfDay()))
            .thenReturn(List.of(todoMission(MISSION), completed));
        when(missionRepository.findAllForList(FAMILY, Set.of(MissionStatus.PROPOSED, MissionStatus.TODO,
            MissionStatus.VERIFICATION_REQUESTED, MissionStatus.REJECTED, MissionStatus.COMPLETED), DATE.atStartOfDay()))
            .thenReturn(List.of(todoMission(MISSION), proposal(11L, DATE, DATE), completed));

        assertThat(service.listMissions(CHILD, new MissionSearchRequest(DATE, null), null)).extracting(MissionResponse::missionId)
            .containsExactly(MISSION, 11L, 12L);
        assertThat(service.listMissions(CHILD, new MissionSearchRequest(DATE, List.of()), null)).extracting(MissionResponse::missionId)
            .containsExactly(MISSION, 11L, 12L);
        assertThat(service.getMissionSummary(CHILD, new MissionSearchRequest(DATE, null), null)).isEqualTo(new MissionSummaryResponse(2, 1, 1));
    }

    // 날짜와 저장 상태를 지정하면 기존처럼 그 조건으로 조회한다.
    @Test
    void 날짜별_목록은_보낸_저장_상태로_조회한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        when(missionRepository.findAllForList(FAMILY, List.of(MissionStatus.COMPLETED), DATE.atStartOfDay()))
            .thenReturn(List.of(todoMission(MISSION)));

        assertThat(service.listMissions(CHILD, new MissionSearchRequest(DATE, List.of(MissionStatus.COMPLETED)), null))
            .extracting(MissionResponse::missionId).containsExactly(MISSION);
    }

    // 과거 날짜를 조회해도 화면 분류는 한국 오늘 날짜를 쓴다. 마감 다음 날 자정에 TODO만 종료로 옮긴다.
    @ParameterizedTest
    @CsvSource({"2026-11-22T14:59:59Z, 2", "2026-11-22T15:00:00Z, 1"})
    void 화면_분류는_요청_날짜가_아닌_한국_자정에_바뀐다(Instant instant, int activeCount) {
        service = new MissionService(missionRepository, historyRepository, userService, familyService, events,
            Clock.fixed(instant, new TimeConfig().clock().getZone()), imageService, pointService, characterService);
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission todo = todoMission(10L);
        Mission pending = todoMission(11L);
        pending.requestCompletion();
        MissionSearchRequest request = new MissionSearchRequest(DATE.minusDays(1), List.of(MissionStatus.TODO,
            MissionStatus.VERIFICATION_REQUESTED));
        when(missionRepository.findAllForList(FAMILY, request.statuses(), DATE.minusDays(1).atStartOfDay()))
            .thenReturn(List.of(todo, pending));

        assertThat(service.listMissions(CHILD, request, MissionListView.IN_PROGRESS)).hasSize(activeCount);
        assertThat(service.getMissionSummary(CHILD, request, MissionListView.IN_PROGRESS))
            .isEqualTo(new MissionSummaryResponse(activeCount, 0, activeCount));
        assertThat(todo.getStatus()).isEqualTo(MissionStatus.TODO);
        assertThat(pending.getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
    }

    // 조건 없이 인증 목록을 조회하면 모든 상태·날짜로 조회하고, 미션 조회 순서가 달라도 마지막 인증 요청이 최근인 순서를 유지한다.
    @Test
    void 조건_없는_인증_목록은_모든_상태를_마지막_인증_요청순으로_반환한다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission older = todoMission(20L);
        older.requestCompletion();
        Mission newer = todoMission(10L);
        newer.requestCompletion();
        newer.approveCompletion();
        List<Long> ids = List.of(10L, 20L);
        when(historyRepository.findMissionIdsWithActionsOrderByLatestMatchingHistory(FAMILY,
            Set.of(MissionActionType.COMPLETION_RETRIED, MissionActionType.COMPLETION_REQUESTED),
            EnumSet.allOf(MissionStatus.class), null)).thenReturn(ids);
        when(missionRepository.findAllById(ids)).thenReturn(List.of(older, newer));

        assertThat(service.listCompletionRequests(PARENT, new MissionSearchRequest(null, List.of())))
            .extracting(MissionResponse::missionId).containsExactly(10L, 20L);
    }

    // 등록 요청 목록에 날짜와 상태를 주면 그날 0시와 보낸 상태만으로 조회한다.
    @Test
    void 등록_요청_목록은_보낸_날짜와_상태로_조회한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        when(historyRepository.findMissionIdsWithActionsOrderByLatestMatchingHistory(FAMILY,
            Set.of(MissionActionType.REGISTRATION_RESUBMITTED, MissionActionType.REGISTRATION_REQUESTED),
            List.of(MissionStatus.PROPOSED), DATE.atStartOfDay())).thenReturn(List.of(3L));
        when(missionRepository.findAllById(List.of(3L))).thenReturn(List.of(proposal(3L, DATE, DATE)));

        assertThat(service.listRegistrationRequests(CHILD, new MissionSearchRequest(DATE, List.of(MissionStatus.PROPOSED))))
            .extracting(MissionResponse::missionId).containsExactly(3L);
    }

    // 등록 요청에 날짜만 주거나 빈 상태를 주면 PROPOSED로 제한하지 않는다. 이미 승인·완료된 요청도 해당 행동 이력순에 포함한다.
    @Test
    void 등록_요청의_날짜만으로는_대기_상태로_제한하지_않는다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission approved = proposal(3L, DATE, DATE);
        approved.approveRegistration(DATE, PARENT, null);
        Mission completed = proposal(4L, DATE, DATE);
        completed.approveRegistration(DATE, PARENT, null);
        completed.requestCompletion();
        completed.approveCompletion();
        when(historyRepository.findMissionIdsWithActionsOrderByLatestMatchingHistory(FAMILY,
            Set.of(MissionActionType.REGISTRATION_RESUBMITTED, MissionActionType.REGISTRATION_REQUESTED),
            EnumSet.allOf(MissionStatus.class), DATE.atStartOfDay())).thenReturn(List.of(4L, 3L));
        when(missionRepository.findAllById(List.of(4L, 3L))).thenReturn(List.of(approved, completed));

        for (MissionSearchRequest request : List.of(new MissionSearchRequest(DATE, null), new MissionSearchRequest(DATE, List.of()))) {
            assertThat(service.listRegistrationRequests(CHILD, request)).extracting(MissionResponse::status)
                .containsExactly(MissionStatus.COMPLETED, MissionStatus.TODO);
        }
    }

    // 등록 반려와 인증 반려 뒤 재도전한 미션은 마지막 인증의 사진·메시지·시각과 마지막 반려 사유를 함께 보여준다.
    @Test
    void 상세는_최근_인증과_최근_반려를_각각_고른다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission mission = proposal(MISSION, DATE, DATE);
        mission.approveRegistration(DATE, PARENT, null);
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
        assertThat(detail.completionRequestedAt()).isEqualTo(DATE.atTime(15, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime());
        assertThat(detail.rejectionReason()).isEqualTo("사진 보완");
        assertThat(detail.createdBy()).isEqualTo(new MissionUserResponse(CHILD, "차카", FamilyRole.CHILD));
        assertThat(detail.assignedChild()).isEqualTo(detail.createdBy());
    }

    // 이력의 행동자는 사용자 조회 순서와 관계없이 ID로 닉네임을 맞추고, 담당 자녀면 CHILD 아니면 PARENT로 표시한다.
    @Test
    void 이력순으로_행동자의_닉네임과_역할을_연결한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(todoMission(MISSION)));
        MissionHistory created = MissionHistory.create(MISSION, PARENT, MissionActionType.CREATED, null, null);
        MissionHistory requested = MissionHistory.create(MISSION, CHILD, MissionActionType.COMPLETION_REQUESTED, null, "book.jpg");
        // 저장된 이력에는 생성 시각이 항상 있다.
        List.of(created, requested).forEach(history -> ReflectionTestUtils.setField(history, "createdAt", DATE.atStartOfDay()));
        when(historyRepository.findAllByMissionIdOrderByIdAsc(MISSION)).thenReturn(List.of(created, requested));
        when(userService.listUsers(List.of(PARENT, CHILD))).thenReturn(List.of(user(CHILD, "차카"), user(PARENT, "우가")));

        assertThat(service.listMissionHistories(CHILD, MISSION)).extracting(MissionHistoryResponse::actor)
            .containsExactly(new MissionUserResponse(PARENT, "우가", FamilyRole.PARENT),
                new MissionUserResponse(CHILD, "차카", FamilyRole.CHILD));
    }

    private void stubRequester(Long userId, FamilyRole role) {
        when(familyService.getFamilyMemberByUserId(userId)).thenReturn(FamilyMember.create(FAMILY, userId, role));
    }

    // 같은 가족의 다른 부모와 자녀는 담당 부모 전용 수정·삭제를 할 수 없고 금액·이력도 바뀌지 않는다.
    @Test
    void 담당_부모_외에는_수정과_삭제를_거절한다() {
        Mission mission = todoMission(MISSION);
        stubRequester(CHILD, FamilyRole.CHILD);
        stubRequester(99L, FamilyRole.PARENT);
        stubLockedMission(mission);
        MissionUpdateRequest update = new MissionUpdateRequest("변경", null, null, null, null, null);
        assertError(() -> service.updateMission(CHILD, MISSION, update), ErrorCode.FORBIDDEN);
        assertError(() -> service.deleteMission(CHILD, MISSION), ErrorCode.FORBIDDEN);
        assertError(() -> service.updateMission(99L, MISSION, update), ErrorCode.FORBIDDEN);
        assertError(() -> service.deleteMission(99L, MISSION), ErrorCode.FORBIDDEN);
        assertThat(mission.getTitle()).isEqualTo(TITLE);
        verifyNoInteractions(historyRepository, events, pointService, characterService, imageService);
    }

    // 과거 데이터가 TODO이고 신규 첫 인증 표식이 없어도 인증 요청 이력이 있으면 수정·삭제를 막는다.
    @Test
    void 과거_인증_이력이_있으면_상태만으로_변경을_허용하지_않는다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = todoMission(MISSION);
        stubLockedMission(mission);
        when(historyRepository.existsByMissionIdAndActionTypeIn(MISSION,
            Set.of(MissionActionType.COMPLETION_REQUESTED, MissionActionType.COMPLETION_RETRIED))).thenReturn(true);
        assertError(() -> service.updateMission(PARENT, MISSION,
            new MissionUpdateRequest("변경", null, null, null, null, null)), ErrorCode.MISSION_INVALID_STATUS);
        assertError(() -> service.deleteMission(PARENT, MISSION), ErrorCode.MISSION_INVALID_STATUS);
        assertThat(mission.getDeletedAt()).isNull();
        assertThat(mission.getRewardPoint()).isEqualTo(30);
        verifyNoInteractions(events, pointService, characterService, imageService);
    }

    // 이미 삭제된 행이 목 조회에 남아도 인증·상세·이력은 404이며 사진 저장과 보상이 실행되지 않는다.
    @Test
    void 삭제_미션은_조회와_인증에서_없는_것으로_처리한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission mission = todoMission(MISSION);
        mission.deleteBeforeFirstCompletion(DATE.atStartOfDay());
        stubLockedMission(mission);
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(mission));
        assertError(() -> service.requestCompletion(CHILD, MISSION, PROOF), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> service.getMission(CHILD, MISSION), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> service.listMissionHistories(CHILD, MISSION), ErrorCode.MISSION_NOT_FOUND);
        verifyNoInteractions(historyRepository, imageService, pointService, characterService, events);
    }

    // 삭제된 미션의 지연 이벤트와 마감 전에 완료한 미션은 전송 대상으로 반환하지 않는다. 실제 DB 경계는 통합 테스트에서 다룬다.
    @Test
    void 삭제와_상태_변경_후에는_지연_알림을_보내지_않는다() {
        Mission mission = todoMission(MISSION);
        mission.deleteBeforeFirstCompletion(DATE.atStartOfDay());
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(mission));
        assertThat(service.findNotificationTarget(MISSION, false)).isEmpty();
        assertThat(service.findNotificationTarget(MISSION, true)).isEmpty();
        Mission completed = todoMission(MISSION);
        completed.requestCompletion();
        completed.approveCompletion();
        when(missionRepository.findById(MISSION)).thenReturn(Optional.of(completed));
        assertThat(service.findNotificationTarget(MISSION, true)).isEmpty();
    }

    // 다른 가족의 부모는 담당자 ID가 일치해도 미션 존재를 노출하지 않고 수정·삭제를 404로 거절한다.
    @Test
    void 다른_가족은_담당자_검사_전에_미션을_숨긴다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = Mission.create(99L, PARENT, CHILD, TITLE, null, DATE, DATE, 37);
        ReflectionTestUtils.setField(mission, "id", MISSION);
        stubLockedMission(mission);
        assertError(() -> service.deleteMission(PARENT, MISSION), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> service.updateMission(PARENT, MISSION,
            new MissionUpdateRequest("변경", null, null, null, null, null)), ErrorCode.MISSION_NOT_FOUND);
        verifyNoInteractions(historyRepository, imageService, events, pointService, characterService);
    }

    // 실제 생성 서비스가 난이도·금액 충돌을 저장 전에 거절해 신규 제안·이력·보상을 남기지 않는다.
    @Test
    void 신규_난이도와_금액_충돌은_저장하기_전에_거절한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        assertError(() -> service.createMission(CHILD, new MissionCreateRequest(TITLE, null, DATE, 500L, null,
            null, com.ject.oogachaka.mission.enums.MissionDifficulty.LOW)), ErrorCode.INVALID_REQUEST);
        verifyNoInteractions(missionRepository, historyRepository, imageService, events, pointService, characterService);
    }

    // 정상 첫 전환의 미수정 TODO·반려 미션은 두 경로 모두 버전 없는 기존 요청을 계속 받는다.
    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void 미수정_기존_미션은_버전_없는_두_사진_경로를_유지한다(boolean rejected, boolean upload) {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission mission = todoMission(MISSION);
        if (rejected) {
            mission.requestCompletion();
            mission.rejectCompletion();
        }
        stubLockedMission(mission);
        if (upload) {
            MultipartFile file = mock(MultipartFile.class);
            when(imageService.store(CHILD, file)).thenReturn("legacy-proof");
            service.requestCompletion(CHILD, MISSION, new MissionCompletionUploadRequest(null), file);
            verify(imageService).store(CHILD, file);
        } else {
            service.requestCompletion(CHILD, MISSION, PROOF);
            verifyNoInteractions(imageService);
        }
        assertThat(mission.getConditionVersion()).isZero();
        assertThat(mission.getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        verifyNoInteractions(pointService, characterService);
    }

    // 잠금 뒤 버전이 다르거나 빠지면 두 인증 경로 모두 사진·상태·이력·알림·지급 전에 중단한다.
    @Test
    void 수정된_조건의_누락과_옛_버전은_부작용_없이_거절한다() {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission mission = todoMission(MISSION);
        mission.updateBeforeFirstCompletion("변경", null, null, null, null, null);
        stubLockedMission(mission);
        MultipartFile file = mock(MultipartFile.class);
        for (Long version : java.util.Arrays.asList(null, 0L)) {
            assertError(() -> service.requestCompletion(CHILD, MISSION,
                new MissionCompletionRequest("old.jpg", "옛 사진", version)), ErrorCode.MISSION_CONDITIONS_CHANGED);
            assertError(() -> service.requestCompletion(CHILD, MISSION,
                new MissionCompletionUploadRequest("옛 사진", version), file), ErrorCode.MISSION_CONDITIONS_CHANGED);
        }
        assertThat(mission.getStatus()).isEqualTo(MissionStatus.TODO);
        assertThat(mission.getFirstCompletionRequestedAt()).isNull();
        assertThat(mission.getConditionVersion()).isEqualTo(1);
        assertThat(mission.getRewardPoint()).isEqualTo(30);
        verifyNoInteractions(historyRepository, imageService, events, pointService, characterService);
    }

    // 재조회한 최신 버전은 두 인증 경로에서 한 번 수락하고 같은 요청 재시도는 중복 이력·사진을 남기지 않는다.
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void 최신_조건을_확인한_인증만_한_번_수락한다(boolean upload) {
        stubRequester(CHILD, FamilyRole.CHILD);
        Mission mission = todoMission(MISSION);
        mission.updateBeforeFirstCompletion("변경", null, null, null, null, null);
        stubLockedMission(mission);
        MultipartFile file = mock(MultipartFile.class);
        if (upload) when(imageService.store(CHILD, file)).thenReturn("proof-id");
        Runnable request = () -> {
            if (upload) service.requestCompletion(CHILD, MISSION, new MissionCompletionUploadRequest(null, 1L), file);
            else service.requestCompletion(CHILD, MISSION, new MissionCompletionRequest("proof.jpg", null, 1L));
        };
        request.run();
        assertError(request::run, ErrorCode.MISSION_INVALID_STATUS);
        assertThat(mission.getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        verify(historyRepository).save(any(MissionHistory.class));
        if (upload) verify(imageService).store(CHILD, file);
        else verifyNoInteractions(imageService);
        verifyNoInteractions(pointService, characterService);
    }

    // 구버전 쓰기로 담당자가 비면 생성자나 같은 가족 부모라는 이유만으로 수정·삭제 권한을 복원하지 않는다.
    @Test
    void 담당자가_없는_과거_행은_임의로_복구하지_않는다() {
        stubRequester(PARENT, FamilyRole.PARENT);
        Mission mission = todoMission(MISSION);
        ReflectionTestUtils.setField(mission, "assignedParentId", null);
        stubLockedMission(mission);
        assertError(() -> service.updateMission(PARENT, MISSION,
            new MissionUpdateRequest("변경", null, null, null, null, null)), ErrorCode.FORBIDDEN);
        assertError(() -> service.deleteMission(PARENT, MISSION), ErrorCode.FORBIDDEN);
        assertThat(mission.getAssignedParentId()).isNull();
        verifyNoInteractions(historyRepository, imageService, events, pointService, characterService);
    }

    private User user(Long id, String nickname) {
        User user = User.create(nickname);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private Mission proposal(Long id, LocalDate start, LocalDate end) {
        Mission mission = Mission.propose(FAMILY, CHILD, TITLE, null, start, end, 30L);
        ReflectionTestUtils.setField(mission, "id", id);
        return mission;
    }

    private Mission todoMission(Long id) {
        Mission mission = Mission.create(FAMILY, PARENT, CHILD, TITLE, null, DATE, DATE, 30L);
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

    private void verifyEvent(MissionActionType action, String title) {
        verify(events).publishEvent(new MissionEvent(action, MISSION, FAMILY, CHILD, title));
    }

    private void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
    }

    private void assertParentDecisionErrors(Long userId, MissionDecisionRequest request, ErrorCode code) {
        assertError(() -> service.decideRegistration(userId, MISSION, request), code);
        assertError(() -> service.decideCompletion(userId, MISSION, request), code);
    }
}
