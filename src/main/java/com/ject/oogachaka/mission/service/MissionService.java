package com.ject.oogachaka.mission.service;

import com.ject.oogachaka.character.service.CharacterService;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.ImageUrls;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCompletionUploadRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSearchRequest;
import com.ject.oogachaka.mission.dto.MissionSummaryResponse;
import com.ject.oogachaka.mission.dto.MissionUpdateRequest;
import com.ject.oogachaka.mission.dto.MissionNotificationTarget;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.Optional;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MissionService {

    // 날짜별 요약에서 세는 상태. 부모가 등록을 확정한 미션만 센다(등록 대기·반려 제외).
    private static final Set<MissionStatus> SUMMARY_STATUSES = Set.of(MissionStatus.TODO,
        MissionStatus.VERIFICATION_REQUESTED, MissionStatus.REJECTED, MissionStatus.COMPLETED);
    // 날짜별 목록에서 상태를 보내지 않았을 때의 기본값. 반려된 등록 요청만 빼고 등록 대기 건까지 보여 준다.
    private static final Set<MissionStatus> LIST_STATUSES = Set.of(MissionStatus.PROPOSED, MissionStatus.TODO,
        MissionStatus.VERIFICATION_REQUESTED, MissionStatus.REJECTED, MissionStatus.COMPLETED);
    // 등록 요청 목록에 올릴 행동. 첫 등록 요청과 반려 후 재요청을 같은 요청으로 본다.
    private static final Set<MissionActionType> REGISTRATION_REQUESTS = Set.of(MissionActionType.REGISTRATION_REQUESTED,
        MissionActionType.REGISTRATION_RESUBMITTED);
    // 인증 목록과 상세의 최근 인증에 쓰는 행동. 첫 인증과 반려 후 재도전을 같은 인증 요청으로 본다.
    private static final Set<MissionActionType> COMPLETION_REQUESTS = Set.of(MissionActionType.COMPLETION_REQUESTED,
        MissionActionType.COMPLETION_RETRIED);

    private final MissionRepository missionRepository;
    private final MissionHistoryRepository missionHistoryRepository;
    private final UserService userService;
    private final FamilyService familyService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final ImageService imageService;
    private final PointService pointService;
    private final CharacterService characterService;

    // 마감 알림 대상. 종료일이 오늘이고 자녀가 아직 인증을 보내지 않은(TODO·REJECTED) 미션이다.
    public List<Mission> listMissionsDueToday() {
        return missionRepository.findAllByEndAtAndStatusIn(LocalDate.now(clock).atStartOfDay(),
            List.of(MissionStatus.TODO, MissionStatus.REJECTED));
    }

    @Transactional
    public MissionResponse createMission(Long userId, MissionCreateRequest request) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        MissionDifficulty difficulty = MissionDifficulty.resolveNew(request.difficulty(), request.rewardPoint());
        LocalDate today = LocalDate.now(clock);
        if (member.getFamilyRole() == FamilyRole.CHILD) {
            Mission mission = Mission.propose(member.getFamilyId(), userId, request.title(),
                request.content(), today, request.endDate(), difficulty.getRewardPoint());
            mission.initializePolicy(request.category(), difficulty);
            mission = missionRepository.save(mission);
            recordAndPublishEvent(mission, userId, MissionActionType.REGISTRATION_REQUESTED);
            return MissionResponse.from(mission);
        }

        Long childId = request.assignedChildId();
        // 부모는 같은 가족의 자녀에게만 미션을 줄 수 있다.
        if (childId == null || !familyService.listUserIds(member.getFamilyId(), FamilyRole.CHILD).contains(childId)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        Mission mission = Mission.create(member.getFamilyId(), userId, childId, request.title(),
            request.content(), today, request.endDate(), difficulty.getRewardPoint());
        mission.initializePolicy(request.category(), difficulty);
        mission = missionRepository.save(mission);
        recordAndPublishEvent(mission, userId, MissionActionType.CREATED);
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse decideRegistration(Long userId, Long missionId, MissionDecisionRequest request) {
        Mission mission = validateParentDecisionAndLockMission(userId, missionId, request);
        if (request.approved()) {
            mission.approveRegistration(LocalDate.now(clock), userId, request.difficulty());
            recordAndPublishEvent(mission, userId, MissionActionType.REGISTRATION_APPROVED);
        } else {
            if (request.difficulty() != null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            mission.rejectRegistration();
            recordAndPublishEvent(mission, userId, MissionActionType.REGISTRATION_REJECTED, request.message());
        }
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse resubmitRegistration(Long userId, Long missionId, MissionCreateRequest request) {
        Mission mission = getMissionForAssignedChild(userId, missionId);
        mission.resubmitRegistration(request.title(), request.content(), LocalDate.now(clock), request.endDate(),
            request.category(), request.difficulty(), request.rewardPoint());
        recordAndPublishEvent(mission, userId, MissionActionType.REGISTRATION_RESUBMITTED);
        return MissionResponse.from(mission);
    }

    @Transactional
    public MissionResponse requestCompletion(Long userId, Long missionId, MissionCompletionRequest request) {
        return requestCompletion(userId, missionId, request.message(), request.imageUrl(), null, request.expectedConditionVersion());
    }

    @Transactional
    public MissionResponse requestCompletion(Long userId, Long missionId, MissionCompletionUploadRequest request, MultipartFile file) {
        return requestCompletion(userId, missionId, request.message(), null, file, request.expectedConditionVersion());
    }

    private MissionResponse requestCompletion(Long userId, Long missionId, String message, String imageUrl, MultipartFile file,
        Long expectedConditionVersion) {
        Mission mission = getMissionForAssignedChild(userId, missionId);
        mission.validateConditionVersion(expectedConditionVersion);
        if (ImageUrls.isProtected(imageUrl)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        MissionActionType action = mission.getStatus() == MissionStatus.REJECTED
            ? MissionActionType.COMPLETION_RETRIED : MissionActionType.COMPLETION_REQUESTED;
        mission.requestCompletion();
        String imageId = file == null ? null : imageService.store(userId, file);
        recordAndPublishEvent(mission, MissionHistory.create(mission.getId(), userId, action, message, imageUrl, imageId));
        return MissionResponse.from(mission);
    }

    // 미션 → 사용자 → 캐릭터 순으로 잠근다. 캐릭터 서비스와 같이 간격 잠금을 피하도록 READ COMMITTED로 연다.
    // 보상 서비스는 이 트랜잭션에 참여하므로 지급이나 이력 저장 실패 시 완료 상태도 함께 롤백된다.
    // 컨트롤러는 바깥 트랜잭션 없이 호출한다. 이미 열린 트랜잭션 안에서 부르면 격리 수준은 바깥 것을 따른다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MissionResponse decideCompletion(Long userId, Long missionId, MissionDecisionRequest request) {
        Mission mission = validateParentDecisionAndLockMission(userId, missionId, request);
        if (request.difficulty() != null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (request.approved()) {
            mission.approveCompletion();
            if (mission.getRewardPoint() > 0) {
                pointService.earn(mission.getAssignedChildId(), mission.getRewardPoint(),
                    PointReason.TASK_REWARD, PointReferenceType.TASK, mission.getId());
            }
            characterService.grantMissionExp(mission.getAssignedChildId());
            recordAndPublishEvent(mission, userId, MissionActionType.COMPLETION_APPROVED);
        } else {
            mission.rejectCompletion();
            recordAndPublishEvent(mission, userId, MissionActionType.COMPLETION_REJECTED, request.message());
        }
        return MissionResponse.from(mission);
    }

    public MissionSummaryResponse getMissionSummary(Long userId, MissionSearchRequest request, MissionListView view) {
        List<Mission> missions = searchMissions(userId, request, view, SUMMARY_STATUSES);
        long completed = missions.stream().filter(mission -> mission.getStatus() == MissionStatus.COMPLETED).count();
        return new MissionSummaryResponse(missions.size(), completed, missions.size() - completed);
    }

    @Transactional
    public MissionResponse updateMission(Long userId, Long missionId, MissionUpdateRequest request) {
        Mission mission = getMissionForAssignedParent(userId, missionId);
        validateNoCompletionHistory(missionId);
        mission.updateBeforeFirstCompletion(request.title(), request.content(), request.endDate(), request.category(),
            request.difficulty(), request.rewardPoint());
        return MissionResponse.from(mission);
    }

    @Transactional
    public void deleteMission(Long userId, Long missionId) {
        Mission mission = getMissionForAssignedParent(userId, missionId);
        validateNoCompletionHistory(missionId);
        mission.deleteBeforeFirstCompletion(LocalDateTime.now(clock));
    }

    private Mission getMissionForAssignedParent(Long userId, Long missionId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.PARENT) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        Mission mission = getFamilyMissionForUpdate(member.getFamilyId(), missionId);
        if (!userId.equals(mission.getAssignedParentId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return mission;
    }

    // 상태나 신규 표식만으로 과거 인증을 놓치지 않도록 기존 이력도 같은 미션 잠금 안에서 확인한다.
    private void validateNoCompletionHistory(Long missionId) {
        if (missionHistoryRepository.existsByMissionIdAndActionTypeIn(missionId, COMPLETION_REQUESTS)) {
            throw new BusinessException(ErrorCode.MISSION_INVALID_STATUS);
        }
    }

    // 전송 직전 상태만 짧게 읽는다. 원 트랜잭션의 AFTER_COMMIT 경계와 분리하고 반환 전에 연결을 반환한다.
    // 판단 전에 커밋된 삭제는 제외한다. 판단 이후 삭제와 실제 외부 전송 사이에는 한 건이 나갈 수 있다.
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<MissionNotificationTarget> findNotificationTarget(Long missionId, boolean deadlineOnly) {
        return missionRepository.findById(missionId).filter(mission -> mission.getDeletedAt() == null)
            .filter(mission -> !deadlineOnly || (LocalDate.now(clock).atStartOfDay().equals(mission.getEndAt())
                && (mission.getStatus() == MissionStatus.TODO || mission.getStatus() == MissionStatus.REJECTED)))
            .map(MissionNotificationTarget::from);
    }

    public List<MissionResponse> listMissions(Long userId, MissionSearchRequest request, MissionListView view) {
        return searchMissions(userId, request, view, LIST_STATUSES).stream().map(MissionResponse::from).toList();
    }

    private List<Mission> searchMissions(Long userId, MissionSearchRequest request, MissionListView view,
        Collection<MissionStatus> defaultStatuses) {
        LocalDateTime date = request.date() == null ? null : request.date().atStartOfDay();
        LocalDate today = LocalDate.now(clock);
        return missionRepository.findAllForList(getFamilyId(userId), request.statusesOr(defaultStatuses), date).stream()
            .filter(mission -> view == null || view.includes(mission.getStatus(), mission.getEndDate(), today))
            .toList();
    }

    public List<MissionResponse> listRegistrationRequests(Long userId, MissionSearchRequest request) {
        return listMissionsWithActionHistory(getFamilyId(userId), REGISTRATION_REQUESTS, request);
    }

    public List<MissionResponse> listCompletionRequests(Long userId, MissionSearchRequest request) {
        return listMissionsWithActionHistory(getFamilyId(userId), COMPLETION_REQUESTS, request);
    }

    public MissionDetailResponse getMission(Long userId, Long missionId) {
        Mission mission = getFamilyMission(getFamilyId(userId), missionId);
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
        Mission mission = getFamilyMission(getFamilyId(userId), missionId);
        List<MissionHistory> histories = missionHistoryRepository.findAllByMissionIdOrderByIdAsc(missionId);
        Map<Long, User> actors = getUsersById(histories.stream().map(MissionHistory::getActorUserId).distinct().toList());
        return histories.stream()
            .map(history -> MissionHistoryResponse.of(history, actors.get(history.getActorUserId()), mission))
            .toList();
    }

    private Long getFamilyId(Long userId) {
        return familyService.getFamilyMemberByUserId(userId).getFamilyId();
    }

    private Mission getFamilyMission(Long familyId, Long missionId) {
        return missionRepository.findById(missionId)
            .filter(mission -> familyId.equals(mission.getFamilyId()) && mission.getDeletedAt() == null)
            .orElseThrow(() -> new BusinessException(ErrorCode.MISSION_NOT_FOUND));
    }

    // 상태를 바꿀 때는 미션을 잠가, 부모 둘이 동시에 승인해 포인트가 두 번 지급되는 것을 막는다.
    private Mission getFamilyMissionForUpdate(Long familyId, Long missionId) {
        return missionRepository.findForUpdateById(missionId)
            .filter(mission -> familyId.equals(mission.getFamilyId()) && mission.getDeletedAt() == null)
            .orElseThrow(() -> new BusinessException(ErrorCode.MISSION_NOT_FOUND));
    }

    // 가족 소속 → 부모 역할 → 반려 사유 순으로 검사한 뒤 미션을 잠근다. 상태 검사는 엔티티에서 한다.
    private Mission validateParentDecisionAndLockMission(Long userId, Long missionId, MissionDecisionRequest request) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.PARENT) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (!request.approved() && (request.message() == null || request.message().isBlank())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return getFamilyMissionForUpdate(member.getFamilyId(), missionId);
    }

    // 등록 재요청과 완료 인증은 미션을 맡은 자녀만 할 수 있다.
    private Mission getMissionForAssignedChild(Long userId, Long missionId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        Mission mission = getFamilyMissionForUpdate(member.getFamilyId(), missionId);
        if (member.getFamilyRole() != FamilyRole.CHILD || !userId.equals(mission.getAssignedChildId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return mission;
    }

    private void recordAndPublishEvent(Mission mission, Long actorId, MissionActionType action) {
        recordAndPublishEvent(mission, MissionHistory.create(mission.getId(), actorId, action, null, null));
    }

    private void recordAndPublishEvent(Mission mission, Long actorId, MissionActionType action, String reason) {
        recordAndPublishEvent(mission, MissionHistory.create(mission.getId(), actorId, action, reason, null));
    }

    // 상태를 바꾼 행동을 이력으로 남기고, 커밋 뒤 푸시가 나가도록 이벤트를 발행한다.
    private void recordAndPublishEvent(Mission mission, MissionHistory history) {
        missionHistoryRepository.save(history);
        eventPublisher.publishEvent(MissionEvent.of(history.getActionType(), mission));
    }

    private List<MissionResponse> listMissionsWithActionHistory(Long familyId, Set<MissionActionType> actions,
        MissionSearchRequest request) {
        LocalDateTime date = request.date() == null ? null : request.date().atStartOfDay();
        List<Long> ids = missionHistoryRepository.findMissionIdsWithActionsOrderByLatestMatchingHistory(familyId, actions,
            request.statusesOr(EnumSet.allOf(MissionStatus.class)), date);
        // 지정한 행동 이력이 있는 미션을 그 행동의 마지막 이력 ID 내림차순으로 다시 맞춘다.
        Map<Long, Mission> missions = missionRepository.findAllById(ids).stream()
            .collect(Collectors.toMap(Mission::getId, Function.identity()));
        return ids.stream().map(missions::get).filter(Objects::nonNull).map(MissionResponse::from).toList();
    }

    private Map<Long, User> getUsersById(Collection<Long> userIds) {
        return userService.listUsers(userIds).stream().collect(Collectors.toMap(User::getId, Function.identity()));
    }
}
