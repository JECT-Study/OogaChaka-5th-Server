package com.ject.oogachaka.mission.service;

import com.ject.oogachaka.family.entity.FamilyMember;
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
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MissionService {

    // 날짜별 요약에서 세는 상태. 부모가 등록을 확정한 미션만 센다(등록 대기·반려 제외).
    private static final Set<MissionStatus> SUMMARY_STATUSES = Set.of(MissionStatus.TODO,
        MissionStatus.VERIFICATION_REQUESTED, MissionStatus.REJECTED, MissionStatus.COMPLETED);
    // 날짜별 목록에 보여 줄 상태. 반려된 등록 요청만 빼고 등록 대기 건까지 보여 준다.
    private static final Set<MissionStatus> LIST_STATUSES = Set.of(MissionStatus.PROPOSED, MissionStatus.TODO,
        MissionStatus.VERIFICATION_REQUESTED, MissionStatus.REJECTED, MissionStatus.COMPLETED);
    // 등록 요청 목록에 올릴 행동. 첫 등록 요청과 반려 후 재요청을 같은 요청으로 본다.
    private static final Set<MissionActionType> REGISTRATION_REQUESTS = Set.of(MissionActionType.REGISTRATION_REQUESTED,
        MissionActionType.REGISTRATION_RESUBMITTED);
    // 인증 목록과 상세의 최근 인증에 쓰는 행동. 첫 인증과 반려 후 재도전을 같은 인증 요청으로 본다.
    private static final Set<MissionActionType> COMPLETION_REQUESTS = Set.of(MissionActionType.COMPLETION_REQUESTED,
        MissionActionType.COMPLETION_RETRIED);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final MissionRepository missionRepository;
    private final MissionHistoryRepository missionHistoryRepository;
    private final UserService userService;
    private final FamilyService familyService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    // 마감 알림 대상. 종료일이 오늘이고 자녀가 아직 인증을 보내지 않은(TODO·REJECTED) 미션이다.
    public List<Mission> listMissionsDueToday() {
        return missionRepository.findAllByEndAtAndStatusIn(today().atStartOfDay(), List.of(MissionStatus.TODO, MissionStatus.REJECTED));
    }

    @Transactional
    public MissionResponse createMission(Long userId, MissionCreateRequest request) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        Mission mission;
        if (member.getFamilyRole() == FamilyRole.PARENT) {
            Long childId = familyService.getChildUserId(member.getFamilyId());
            mission = missionRepository.save(Mission.create(member.getFamilyId(), userId, childId, request.title(),
                request.content(), today(), request.endDate(), request.rewardPoint()));
            saveHistory(mission, userId, MissionActionType.CREATED, null, null);
            eventPublisher.publishEvent(new MissionCreatedEvent(mission.getId(), childId));
        } else {
            mission = missionRepository.save(Mission.propose(member.getFamilyId(), userId, request.title(),
                request.content(), today(), request.endDate(), request.rewardPoint()));
            saveHistory(mission, userId, MissionActionType.REGISTRATION_REQUESTED, null, null);
            eventPublisher.publishEvent(new MissionRegistrationRequestedEvent(mission.getId(), userId, mission.getTitle()));
        }
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse decideRegistration(Long userId, Long missionId, MissionDecisionRequest request) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        validateParentDecision(member, request);
        Mission mission = getFamilyMission(member.getFamilyId(), missionId, true);
        if (request.approved()) {
            mission.approveRegistration(today());
            saveHistory(mission, userId, MissionActionType.REGISTRATION_APPROVED, null, null);
            eventPublisher.publishEvent(new MissionRegistrationApprovedEvent(missionId, mission.getAssignedChildId(),
                mission.getTitle()));
        } else {
            mission.rejectRegistration();
            saveHistory(mission, userId, MissionActionType.REGISTRATION_REJECTED, request.message(), null);
            eventPublisher.publishEvent(new MissionRegistrationRejectedEvent(missionId, mission.getAssignedChildId()));
        }
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse resubmitRegistration(Long userId, Long missionId, MissionCreateRequest request) {
        Mission mission = getAssignedMission(userId, missionId);
        mission.resubmitRegistration(request.title(), request.content(), today(), request.endDate(), request.rewardPoint());
        saveHistory(mission, userId, MissionActionType.REGISTRATION_RESUBMITTED, null, null);
        eventPublisher.publishEvent(new MissionRegistrationRequestedEvent(missionId, userId, mission.getTitle()));
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse requestCompletion(Long userId, Long missionId, MissionCompletionRequest request) {
        Mission mission = getAssignedMission(userId, missionId);
        MissionActionType action = mission.getStatus() == MissionStatus.REJECTED
            ? MissionActionType.COMPLETION_RETRIED : MissionActionType.COMPLETION_REQUESTED;
        mission.requestCompletion();
        saveHistory(mission, userId, action, request.message(), request.imageUrl());
        eventPublisher.publishEvent(new MissionCompletionRequestedEvent(missionId, userId, mission.getTitle()));
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse decideCompletion(Long userId, Long missionId, MissionDecisionRequest request) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        validateParentDecision(member, request);
        Mission mission = getFamilyMission(member.getFamilyId(), missionId, true);
        if (request.approved()) {
            mission.approveCompletion();
            userService.addPoint(mission.getAssignedChildId(), mission.getRewardPoint());
            saveHistory(mission, userId, MissionActionType.COMPLETION_APPROVED, null, null);
            eventPublisher.publishEvent(new MissionCompletionApprovedEvent(missionId, mission.getAssignedChildId()));
        } else {
            mission.rejectCompletion();
            saveHistory(mission, userId, MissionActionType.COMPLETION_REJECTED, request.message(), null);
            eventPublisher.publishEvent(new MissionCompletionRejectedEvent(missionId, mission.getAssignedChildId()));
        }
        return MissionResponse.from(mission);
    }

    public MissionSummaryResponse getMissionSummary(Long userId, LocalDate date) {
        Long familyId = getFamilyId(userId);
        List<Mission> missions = missionRepository.findAllOnDate(familyId, SUMMARY_STATUSES, date.atStartOfDay());
        long completed = missions.stream().filter(mission -> mission.getStatus() == MissionStatus.COMPLETED).count();
        return new MissionSummaryResponse(missions.size(), completed, missions.size() - completed);
    }

    public List<MissionResponse> listMissions(Long userId, LocalDate date) {
        Long familyId = getFamilyId(userId);
        return missionRepository.findAllOnDate(familyId, LIST_STATUSES, date.atStartOfDay()).stream()
            .map(MissionResponse::from)
            .toList();
    }

    public List<MissionResponse> listRegistrationRequests(Long userId, LocalDate date) {
        return listByLatestAction(getFamilyId(userId), REGISTRATION_REQUESTS).stream()
            .filter(mission -> date == null || (mission.getStatus() == MissionStatus.PROPOSED
                && !date.isBefore(mission.getStartDate()) && !date.isAfter(mission.getEndDate())))
            .map(MissionResponse::from)
            .toList();
    }

    public List<MissionResponse> listCompletionRequests(Long userId) {
        return listByLatestAction(getFamilyId(userId), COMPLETION_REQUESTS).stream()
            .map(MissionResponse::from)
            .toList();
    }

    public MissionDetailResponse getMission(Long userId, Long missionId) {
        Mission mission = getFamilyMission(getFamilyId(userId), missionId, false);
        Map<Long, User> users = getUsersById(List.of(mission.getCreatedUserId(), mission.getAssignedChildId()));
        MissionHistory latestCompletion = null;
        String rejectionReason = null;
        for (MissionHistory history : missionHistoryRepository.findAllByMissionIdOrderByIdAsc(missionId)) {
            MissionActionType action = history.getActionType();
            if (COMPLETION_REQUESTS.contains(action)) {
                latestCompletion = history;
            } else if (action == MissionActionType.REGISTRATION_REJECTED || action == MissionActionType.COMPLETION_REJECTED) {
                rejectionReason = history.getMessage();
            }
        }
        return MissionDetailResponse.of(mission, users.get(mission.getCreatedUserId()), users.get(mission.getAssignedChildId()),
            latestCompletion, rejectionReason);
    }

    public List<MissionHistoryResponse> listMissionHistories(Long userId, Long missionId) {
        getFamilyMission(getFamilyId(userId), missionId, false);
        List<MissionHistory> histories = missionHistoryRepository.findAllByMissionIdOrderByIdAsc(missionId);
        Map<Long, User> actors = getUsersById(histories.stream().map(MissionHistory::getActorUserId).distinct().toList());
        return histories.stream().map(history -> MissionHistoryResponse.of(history, actors.get(history.getActorUserId())))
            .toList();
    }

    private Long getFamilyId(Long userId) {
        return familyService.getFamilyMemberByUserId(userId).getFamilyId();
    }

    private Mission getFamilyMission(Long familyId, Long missionId, boolean forUpdate) {
        // 상태 변경 시 미션을 잠가 중복 승인으로 포인트가 두 번 지급되는 것을 막는다.
        Optional<Mission> result = forUpdate
            ? missionRepository.findForUpdateById(missionId) : missionRepository.findById(missionId);
        return result.filter(mission -> familyId.equals(mission.getFamilyId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.MISSION_NOT_FOUND));
    }

    // 등록 재요청과 완료 인증은 미션을 맡은 자녀만 할 수 있다.
    private Mission getAssignedMission(Long userId, Long missionId) {
        Mission mission = getFamilyMission(getFamilyId(userId), missionId, true);
        if (!userId.equals(mission.getAssignedChildId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return mission;
    }

    private void validateParentDecision(FamilyMember member, MissionDecisionRequest request) {
        if (member.getFamilyRole() != FamilyRole.PARENT) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (!request.approved() && (request.message() == null || request.message().isBlank())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
    }

    // 서버 시계는 UTC라서 시작일과 마감 알림에 쓰는 오늘은 한국 날짜로 구한다.
    private LocalDate today() {
        return LocalDate.now(clock.withZone(SEOUL));
    }

    private void saveHistory(Mission mission, Long userId, MissionActionType action, String message, String imageUrl) {
        missionHistoryRepository.save(MissionHistory.create(mission.getId(), userId, action, message, imageUrl));
    }

    private List<Mission> listByLatestAction(Long familyId, Set<MissionActionType> actions) {
        List<Long> ids = missionHistoryRepository.findMissionIdsByLatestAction(familyId, actions);
        Map<Long, Mission> missions = missionRepository.findAllById(ids).stream()
            .collect(Collectors.toMap(Mission::getId, Function.identity()));
        return ids.stream().map(missions::get).toList();
    }

    private Map<Long, User> getUsersById(Collection<Long> userIds) {
        return userService.listUsers(userIds).stream().collect(Collectors.toMap(User::getId, Function.identity()));
    }
}
