package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.character.config.CharacterConfig;
import com.ject.oogachaka.character.config.CharacterExpProperties;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.enums.GrowthStage;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.character.service.CharacterService;
import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.idempotency.IdempotencyService;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.dto.MissionCompletionRequest;
import com.ject.oogachaka.mission.dto.MissionCompletionUploadRequest;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDecisionRequest;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.event.MissionEvent;
import com.ject.oogachaka.mission.repository.MissionHistoryRepository;
import com.ject.oogachaka.mission.repository.MissionRepository;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointHistoryType;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.point.repository.PointHistSpecifications;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.event.TransactionalEventListener;

/** 실제 MySQL과 서비스 프록시로 승인·보상·이력의 원자성, 잠금 및 커밋 후 이벤트 경계를 검증한다. */
@Import({MissionService.class, CharacterService.class, CharacterConfig.class, IdempotencyService.class,
    MissionRewardIntegrationTest.EventConfig.class})
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
class MissionRewardIntegrationTest extends MySqlIntegrationTest {

    private static final MissionDecisionRequest APPROVAL = new MissionDecisionRequest(true, null);
    private static final MissionDecisionRequest REJECTION = new MissionDecisionRequest(false, "다시 찍어 주세요");
    private static final MissionCompletionRequest PROOF = new MissionCompletionRequest("https://example.test/proof.jpg", "완료");
    private static final int ROUNDS = 5;
    private static final long TIMEOUT_SECONDS = 30;

    @Autowired private MissionService missionService;
    @Autowired private FamilyService familyService;
    @Autowired private MissionRepository missionRepository;
    @Autowired private MissionHistoryRepository historyRepository;
    @Autowired private PointHistRepository pointHistRepository;
    @Autowired private PointService pointService;
    @Autowired private UserService userService;
    @Autowired private CharacterService characterService;
    @Autowired private CharacterRepository characterRepository;
    @Autowired private CharacterExpProperties expProperties;
    @Autowired private ImageService imageService;
    @Autowired private CommittedApprovals committedApprovals;
    @MockitoBean(name = "characterExpRandom") private RandomGenerator random;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(2);
        // 실제 설정 범위를 실제로 넘겨받고, 테스트에서는 그 하한을 고른다.
        when(random.nextInt(anyInt(), anyInt())).thenAnswer(invocation -> {
            assertThat((int) invocation.getArgument(0)).isEqualTo(expProperties.getExpPerMissionMin());
            assertThat((int) invocation.getArgument(1)).isEqualTo(expProperties.getExpPerMissionMax() + 1);
            return invocation.getArgument(0);
        });
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    // 별도 캐릭터 생성 API에 해당하는 정상 준비를 마친 자녀가 인증하고, 부모의 첫 승인 때만 전부 지급된다.
    @Test
    void 정상_승인은_잔액_원장_경험치_완료_이력을_한_번만_남긴다() {
        FamilyIds family = family(100, true);
        Long missionId = todo(family, 30);
        missionService.requestCompletion(family.child(), missionId, PROOF);
        assertUnrewarded(family, missionId, MissionStatus.VERIFICATION_REQUESTED, 100);

        assertThat(missionService.decideCompletion(family.parent(), missionId, APPROVAL).status())
            .isEqualTo(MissionStatus.COMPLETED);
        assertError(() -> missionService.decideCompletion(family.otherParent(), missionId, APPROVAL),
            ErrorCode.MISSION_INVALID_STATUS);

        assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
        assertThat(committedMission(missionId).getCompletedAt()).isNotNull();
        assertThat(histories(missionId)).extracting(MissionHistory::getActionType)
            .containsExactly(MissionActionType.CREATED, MissionActionType.COMPLETION_REQUESTED,
                MissionActionType.COMPLETION_APPROVED);
        assertThat(committedApprovals.count(missionId)).isEqualTo(1);
    }

    // 가족 생성 때 캐릭터를 준비하며, 별도 화면 진입이나 앱 생성 요청 없이도 보상을 지급한다.
    @Test
    void 실제_가족_생성_때_캐릭터를_준비해_화면_진입_없이_승인한다() {
        Long parent = newTransaction().execute(status -> userRepository.save(User.create("부모")).getId());
        var created = familyService.createFamily(parent, new FamilyCreateRequest("자녀", null));
        Long child = created.members().stream().filter(member -> member.familyRole() == FamilyRole.CHILD)
            .findFirst().orElseThrow().userId();
        Character initial = characterRepository.findFirstByUserIdOrderByIdAsc(child).orElseThrow();
        assertThat(initial.getName()).isEqualTo("자녀");
        assertThat(initial.getExp()).isZero();
        assertThat(familyMemberRepository.findByUserId(child).orElseThrow().getConnectedAt()).isNull();
        FamilyIds family = new FamilyIds(parent, parent, child);
        Long missionId = verification(family, 30);

        missionService.decideCompletion(parent, missionId, APPROVAL);

        assertRewarded(family, missionId, 30, 30, expProperties.getExpPerMissionMin());
        assertError(() -> characterService.create(child, "늦은 앱 요청"), ErrorCode.CHARACTER_ALREADY_EXISTS);
        assertThat(character(family).getId()).isEqualTo(initial.getId());
        assertThat(character(family).getName()).isEqualTo("자녀");
        assertThat(character(family).getExp()).isEqualTo(expProperties.getExpPerMissionMin());
    }

    // 반려와 재도전까지는 미지급이며, 업로드 인증샷은 승인 뒤에도 같은 이력에서 읽을 수 있다.
    @Test
    void 반려_후_재도전_승인은_새_인증샷을_보존하고_한_번_지급한다() throws IOException {
        FamilyIds family = family(100, true);
        Long missionId = todo(family, 30);
        missionService.requestCompletion(family.child(), missionId, PROOF);
        missionService.decideCompletion(family.parent(), missionId, REJECTION);
        assertUnrewarded(family, missionId, MissionStatus.REJECTED, 100);

        byte[] bytes;
        try (var input = getClass().getResourceAsStream("/images/small.png")) {
            bytes = input.readAllBytes();
        }
        var file = new MockMultipartFile("file", "proof.png", "image/png", bytes);
        missionService.requestCompletion(family.child(), missionId, new MissionCompletionUploadRequest("재도전"), file);
        MissionHistory retry = histories(missionId).get(3);
        assertThat(retry.getActionType()).isEqualTo(MissionActionType.COMPLETION_RETRIED);
        assertThat(retry.getImageId()).isNotNull();
        assertUnrewarded(family, missionId, MissionStatus.VERIFICATION_REQUESTED, 100);

        missionService.decideCompletion(family.otherParent(), missionId, APPROVAL);

        assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
        assertThat(imageService.getImage(family.parent(), retry.getImageId()).content()).isEqualTo(bytes);
        assertThat(histories(missionId)).extracting(MissionHistory::getActionType)
            .containsExactly(MissionActionType.CREATED, MissionActionType.COMPLETION_REQUESTED,
                MissionActionType.COMPLETION_REJECTED, MissionActionType.COMPLETION_RETRIED,
                MissionActionType.COMPLETION_APPROVED);
    }

    // 자녀의 승인·타 가족 부모의 승인·인증 전 승인은 상태와 지급 내역을 바꾸지 않는다.
    @Test
    void 권한_오류와_잘못된_상태는_지급하지_않는다() {
        FamilyIds family = family(100, true);
        FamilyIds stranger = family(0, true);
        Long missionId = todo(family, 30);
        assertError(() -> missionService.decideCompletion(family.parent(), missionId, APPROVAL),
            ErrorCode.MISSION_INVALID_STATUS);
        missionService.requestCompletion(family.child(), missionId, PROOF);
        assertError(() -> missionService.decideCompletion(family.child(), missionId, APPROVAL), ErrorCode.FORBIDDEN);
        assertError(() -> missionService.decideCompletion(stranger.parent(), missionId, APPROVAL), ErrorCode.MISSION_NOT_FOUND);

        assertUnrewarded(family, missionId, MissionStatus.VERIFICATION_REQUESTED, 100);
        assertThat(histories(missionId)).hasSize(2);
        assertThat(committedApprovals.count(missionId)).isZero();
    }

    // 등록 승인과 반려도 완료 보상과 구분한다.
    @Test
    void 등록_결정은_보상을_지급하지_않는다() {
        FamilyIds family = family(100, true);
        var request = new MissionCreateRequest("책 읽기", null, LocalDate.now().plusDays(1), 30L, null);
        Long approved = missionService.createMission(family.child(), request).missionId();
        Long rejected = missionService.createMission(family.child(), request).missionId();

        missionService.decideRegistration(family.parent(), approved, APPROVAL);
        missionService.decideRegistration(family.parent(), rejected, REJECTION);

        assertUnrewarded(family, approved, MissionStatus.TODO, 100);
        assertUnrewarded(family, rejected, MissionStatus.PROPOSAL_REJECTED, 100);
    }

    // 0점은 원장 없이 완료하며 미션당 경험치를 지급한다.
    @Test
    void 영점_미션은_원장_없이_경험치만_지급한다() {
        FamilyIds family = family(100, true);
        Long missionId = verification(family, 0);

        missionService.decideCompletion(family.parent(), missionId, APPROVAL);
        assertError(() -> missionService.decideCompletion(family.parent(), missionId, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);

        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.COMPLETED);
        assertThat(committedPoint(family.child())).isEqualTo(100);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(character(family).getExp()).isEqualTo(expProperties.getExpPerMissionMin());
        assertThat(approvalCount(missionId)).isEqualTo(1);
    }

    // 같은 미션을 부모 둘이 실제 별도 트랜잭션에서 동시에 승인해도 한 번만 지급한다.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 두_부모의_동시_승인은_한_번만_지급한다(boolean createCharacter) throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyIds family = family(100, createCharacter);
            Long missionId = verification(family, 30);

            List<Throwable> errors = concurrently(
                () -> missionService.decideCompletion(family.parent(), missionId, APPROVAL),
                () -> missionService.decideCompletion(family.otherParent(), missionId, APPROVAL));

            assertThat(errors).filteredOn(error -> error == null).hasSize(1);
            assertThat(errors).filteredOn(error -> error != null).singleElement()
                .satisfies(error -> assertThat(((BusinessException) error).getErrorCode()).isEqualTo(ErrorCode.MISSION_INVALID_STATUS));
            assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
            assertThat(committedApprovals.count(missionId)).isEqualTo(1);
            assertCharacterCount(family, 1);
        }
    }

    // 서로 다른 미션은 각각 완료되고, 같은 자녀의 잔액·경험치가 합산되며 원장의 afterPoint도 연결된다.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 같은_자녀의_서로_다른_미션을_동시에_승인하면_모두_적립된다(boolean createCharacter) throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyIds family = family(100, createCharacter);
            Long first = verification(family, 30);
            Long second = verification(family, 40);

            assertThat(concurrently(
                () -> missionService.decideCompletion(family.parent(), first, APPROVAL),
                () -> missionService.decideCompletion(family.otherParent(), second, APPROVAL))).containsOnlyNulls();

            assertThat(committedPoint(family.child())).isEqualTo(170);
            assertThat(character(family).getExp()).isEqualTo(2 * expProperties.getExpPerMissionMin());
            List<PointHist> ledger = pointHistories(family.child());
            assertThat(ledger).extracting(PointHist::getPointReferenceId).containsExactlyInAnyOrder(first, second);
            assertThat(ledger).allSatisfy(row -> {
                assertThat(row.getReason()).isEqualTo(PointReason.TASK_REWARD);
                assertThat(row.getPointReferenceType()).isEqualTo(PointReferenceType.TASK);
            });
            ledger = ledger.stream().sorted(java.util.Comparator.comparing(PointHist::getId)).toList();
            assertThat(ledger.get(0).getAfterPoint()).isEqualTo(100 + ledger.get(0).getAmount());
            assertThat(ledger.get(1).getAfterPoint()).isEqualTo(170);
            assertThat(approvalCount(first)).isEqualTo(1);
            assertThat(approvalCount(second)).isEqualTo(1);
            assertCharacterCount(family, 1);
            assertThat(committedApprovals.count(first)).isEqualTo(1);
            assertThat(committedApprovals.count(second)).isEqualTo(1);
        }
    }

    // 서로 다른 자녀도 캐릭터 인덱스의 간격 잠금 경합 없이 완료된다.
    @Test
    void 서로_다른_자녀의_승인은_교착_없이_각각_지급한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyIds first = family(0, true);
            FamilyIds second = family(0, true);
            Long firstMission = verification(first, 30);
            Long secondMission = verification(second, 40);

            assertThat(concurrently(
                () -> missionService.decideCompletion(first.parent(), firstMission, APPROVAL),
                () -> missionService.decideCompletion(second.parent(), secondMission, APPROVAL))).containsOnlyNulls();

            assertRewarded(first, firstMission, 30, 30, expProperties.getExpPerMissionMin());
            assertRewarded(second, secondMission, 40, 40, expProperties.getExpPerMissionMin());
        }
    }

    // 바깥 REPEATABLE READ에서 사용자·캐릭터를 먼저 읽어도 잠금 뒤 최신 커밋에 더한다.
    @Test
    void 이전_조회_스냅샷이_있어도_최신_잔액과_경험치에_더한다() throws Exception {
        FamilyIds family = family(100, true);
        Long missionId = verification(family, 30);
        newTransaction().executeWithoutResult(status -> {
            assertThat(userService.getUser(family.child()).getPoint()).isEqualTo(100);
            assertThat(characterService.getMine(family.child()).exp()).isZero();
            try {
                executor.submit(() -> {
                    pointService.earn(family.child(), 50, PointReason.TASK_REWARD, PointReferenceType.TASK, missionId + 1);
                    characterService.increaseExp(family.child(), 20);
                }).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
            missionService.decideCompletion(family.parent(), missionId, APPROVAL);
        });

        assertThat(committedPoint(family.child())).isEqualTo(180);
        assertThat(character(family).getExp()).isEqualTo(20 + expProperties.getExpPerMissionMin());
        assertThat(pointHistories(family.child())).extracting(PointHist::getAmount, PointHist::getAfterPoint)
            .containsExactlyInAnyOrder(tuple(50L, 150L), tuple(30L, 180L));
    }

    // 기존에 누락된 자녀도 재가입·화면 진입 없이 이번 승인 보상과 함께 캐릭터를 준비한다.
    @ParameterizedTest
    @ValueSource(longs = {0, 30})
    void 캐릭터가_누락되면_이번_승인에서_준비하고_보상을_한_번_지급한다(long reward) {
        FamilyIds family = family(100, false);
        Long missionId = verification(family, reward);

        missionService.decideCompletion(family.parent(), missionId, APPROVAL);
        assertError(() -> missionService.decideCompletion(family.parent(), missionId, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);

        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.COMPLETED);
        assertThat(committedMission(missionId).getCompletedAt()).isNotNull();
        assertThat(committedPoint(family.child())).isEqualTo(100 + reward);
        assertThat(pointHistories(family.child())).hasSize(reward == 0 ? 0 : 1);
        if (reward > 0) {
            assertThat(pointHistories(family.child()).get(0).getAmount()).isEqualTo(reward);
            assertThat(pointHistories(family.child()).get(0).getAfterPoint()).isEqualTo(100 + reward);
        }
        assertThat(character(family).getName()).isEqualTo("자녀");
        assertThat(character(family).getExp()).isEqualTo(expProperties.getExpPerMissionMin());
        assertCharacterCount(family, 1);
        assertThat(approvalCount(missionId)).isEqualTo(1);
        assertThat(committedApprovals.count(missionId)).isEqualTo(1);
    }

    @Test
    void 누락_캐릭터의_승인과_앱_생성이_동시여도_하나만_남고_보상을_보존한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyIds family = family(100, false);
            Long missionId = verification(family, 30);

            List<Throwable> errors = concurrently(
                () -> missionService.decideCompletion(family.parent(), missionId, APPROVAL),
                () -> characterService.create(family.child(), "앱 이름"));

            assertThat(errors.get(0)).isNull();
            if (errors.get(1) != null) {
                assertThat(errors.get(1)).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CHARACTER_ALREADY_EXISTS));
            }
            assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
            assertCharacterCount(family, 1);
            Character beforeRetry = character(family);
            assertThat(beforeRetry.getName()).isIn("앱 이름", "자녀");
            assertError(() -> characterService.create(family.child(), "뒤늦은 요청"), ErrorCode.CHARACTER_ALREADY_EXISTS);
            assertThat(character(family).getName()).isEqualTo(beforeRetry.getName());
            assertThat(character(family).getExp()).isEqualTo(beforeRetry.getExp());
            assertThat(character(family).getGrowthStage()).isEqualTo(beforeRetry.getGrowthStage());
            assertThat(character(family).getHatchedAt()).isEqualTo(beforeRetry.getHatchedAt());
        }
    }

    @Test
    void 누락_캐릭터_생성_뒤_실패하면_생성과_모든_지급을_롤백하고_재시도한다() {
        FamilyIds family = family(100, false);
        Long missionId = verification(family, 30);

        assertThatThrownBy(() -> newTransaction().executeWithoutResult(status -> {
            missionService.decideCompletion(family.parent(), missionId, APPROVAL);
            missionRepository.flush();
            assertThat(committedApprovals.count(missionId)).isZero();
            throw new IllegalStateException("보상 커밋 전 실패");
        })).isInstanceOf(IllegalStateException.class).hasMessage("보상 커밋 전 실패");

        assertThat(characterRepository.findFirstByUserIdOrderByIdAsc(family.child())).isEmpty();
        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        assertThat(committedMission(missionId).getCompletedAt()).isNull();
        assertThat(committedPoint(family.child())).isEqualTo(100);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(approvalCount(missionId)).isZero();
        assertThat(committedApprovals.count(missionId)).isZero();
        assertThat(histories(missionId)).extracting(MissionHistory::getActionType)
            .containsExactly(MissionActionType.CREATED, MissionActionType.COMPLETION_REQUESTED);
        assertThat(histories(missionId).get(1).getImageUrl()).isEqualTo(PROOF.imageUrl());

        missionService.decideCompletion(family.parent(), missionId, APPROVAL);

        assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
        assertCharacterCount(family, 1);
        assertThat(committedApprovals.count(missionId)).isEqualTo(1);
    }

    @Test
    void 누락_캐릭터는_반려만으로_만들거나_보상하지_않는다() {
        FamilyIds family = family(100, false);
        Long missionId = verification(family, 30);

        missionService.decideCompletion(family.parent(), missionId, REJECTION);

        assertThat(characterRepository.findFirstByUserIdOrderByIdAsc(family.child())).isEmpty();
        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.REJECTED);
        assertThat(committedPoint(family.child())).isEqualTo(100);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(approvalCount(missionId)).isZero();
        assertThat(committedApprovals.count(missionId)).isZero();
        assertThat(histories(missionId).get(1).getImageUrl()).isEqualTo(PROOF.imageUrl());
    }

    // 포인트 오버플로는 지급과 완료 상태를 남기지 않는다.
    @Test
    void 포인트_오버플로는_승인을_롤백한다() {
        FamilyIds family = family(Long.MAX_VALUE, true);
        Long missionId = verification(family, 1);

        assertError(() -> missionService.decideCompletion(family.parent(), missionId, APPROVAL), ErrorCode.POINT_OVERFLOW);

        assertUnrewarded(family, missionId, MissionStatus.VERIFICATION_REQUESTED, Long.MAX_VALUE);
        assertThat(committedApprovals.count(missionId)).isZero();
    }

    // 포인트 적립 뒤 경험치 증가가 실패해도 원장과 잔액까지 되돌아간다.
    @Test
    void 경험치_오버플로는_포인트_적립도_롤백한다() {
        FamilyIds family = family(100, true);
        setExp(family, Integer.MAX_VALUE);
        Long missionId = verification(family, 30);

        assertThatThrownBy(() -> missionService.decideCompletion(family.parent(), missionId, APPROVAL))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("저장 범위");

        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        assertThat(committedMission(missionId).getCompletedAt()).isNull();
        assertThat(committedPoint(family.child())).isEqualTo(100);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(character(family).getExp()).isEqualTo(Integer.MAX_VALUE);
        assertThat(approvalCount(missionId)).isZero();
        assertThat(committedApprovals.count(missionId)).isZero();
    }

    // 실제 SQL flush와 이벤트 발행까지 끝난 뒤 실패해도 상태·원장·경험치·이력을 모두 롤백하고 커밋 리스너는 실행하지 않는다.
    @Test
    void 커밋_전_실패는_모든_변경과_커밋_후_알림을_취소한다() {
        FamilyIds family = family(100, true);
        Long missionId = verification(family, 30);

        assertThatThrownBy(() -> newTransaction().executeWithoutResult(status -> {
            missionService.decideCompletion(family.parent(), missionId, APPROVAL);
            missionRepository.flush();
            assertThat(committedApprovals.count(missionId)).isZero();
            throw new IllegalStateException("커밋 전 실패");
        })).isInstanceOf(IllegalStateException.class).hasMessage("커밋 전 실패");

        assertUnrewarded(family, missionId, MissionStatus.VERIFICATION_REQUESTED, 100);
        assertThat(committedApprovals.count(missionId)).isZero();
        missionService.decideCompletion(family.parent(), missionId, APPROVAL);
        assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
        assertThat(committedApprovals.count(missionId)).isEqualTo(1);
    }

    // 설정 임계값의 직전과 도달을 모두 검증하고, 이미 부화한 캐릭터의 부화 시각을 보존한다.
    @ParameterizedTest
    @CsvSource({"BABY,-1", "BABY,0", "JUVENILE,-1", "JUVENILE,0", "ADULT,-1", "ADULT,0"})
    void 승인_경험치는_설정의_성장_경계를_따른다(GrowthStage boundary, int offset) {
        FamilyIds family = family(0, true);
        int expectedExp = expProperties.stageStart(boundary) + offset;
        setExp(family, expectedExp - expProperties.getExpPerMissionMin());
        LocalDateTime beforeHatchedAt = character(family).getHatchedAt();
        Long missionId = verification(family, 1);

        missionService.decideCompletion(family.parent(), missionId, APPROVAL);

        Character result = character(family);
        assertThat(result.getExp()).isEqualTo(expectedExp);
        assertThat(result.getGrowthStage()).isEqualTo(expProperties.stageOf(expectedExp));
        if (beforeHatchedAt != null) {
            assertThat(result.getHatchedAt()).isEqualTo(beforeHatchedAt);
        } else if (result.getGrowthStage() == GrowthStage.EGG) {
            assertThat(result.getHatchedAt()).isNull();
        } else {
            assertThat(result.getHatchedAt()).isNotNull();
        }
    }

    // 추첨 상한도 실제 서비스로 전달하고 ADULT 이후 경험치를 누적한다.
    @Test
    void 최대_경험치를_지급하고_최종_성장_단계를_유지한다() {
        doReturn(expProperties.getExpPerMissionMax()).when(random).nextInt(anyInt(), anyInt());
        FamilyIds family = family(0, true);
        int initial = expProperties.stageStart(GrowthStage.ADULT);
        setExp(family, initial);
        LocalDateTime hatchedAt = character(family).getHatchedAt();
        Long missionId = verification(family, 1);

        missionService.decideCompletion(family.parent(), missionId, APPROVAL);

        assertThat(character(family).getExp()).isEqualTo(initial + expProperties.getExpPerMissionMax());
        assertThat(character(family).getGrowthStage()).isEqualTo(GrowthStage.ADULT);
        assertThat(character(family).getHatchedAt()).isEqualTo(hatchedAt);
    }

    private FamilyIds family(long point, boolean createCharacter) {
        FamilyIds family = newTransaction().execute(status -> {
            User parent = userRepository.save(User.create("부모"));
            User otherParent = userRepository.save(User.create("다른 부모"));
            User child = User.createChild("자녀", null);
            child.changePoint(point);
            userRepository.save(child);
            Family saved = familyRepository.save(Family.create());
            familyMemberRepository.save(FamilyMember.create(saved.getId(), parent.getId(), FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(saved.getId(), otherParent.getId(), FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(saved.getId(), child.getId(), FamilyRole.CHILD));
            return new FamilyIds(parent.getId(), otherParent.getId(), child.getId());
        });
        if (createCharacter) {
            characterService.create(family.child(), "차근이");
        }
        return family;
    }

    private Long todo(FamilyIds family, long reward) {
        return missionService.createMission(family.parent(),
            new MissionCreateRequest("책 읽기", null, LocalDate.now().plusDays(1), reward, family.child())).missionId();
    }

    private Long verification(FamilyIds family, long reward) {
        Long missionId = todo(family, reward);
        missionService.requestCompletion(family.child(), missionId, PROOF);
        return missionId;
    }

    private void setExp(FamilyIds family, int exp) {
        newTransaction().executeWithoutResult(status -> {
            userService.lockUser(family.child());
            Character character = characterRepository.findByUserIdForUpdate(family.child()).get(0);
            GrowthStage stage = expProperties.stageOf(exp);
            character.applyGrowth(exp, stage, stage == GrowthStage.EGG ? null : LocalDateTime.of(2026, 1, 1, 0, 0));
        });
    }

    private Mission committedMission(Long missionId) {
        return missionRepository.findById(missionId).orElseThrow();
    }

    private Character character(FamilyIds family) {
        return characterRepository.findFirstByUserIdOrderByIdAsc(family.child()).orElseThrow();
    }

    private void assertCharacterCount(FamilyIds family, int expected) {
        Integer actual = newTransaction().execute(status -> characterRepository.findByUserIdForUpdate(family.child()).size());
        assertThat(actual).isEqualTo(expected);
    }

    private List<MissionHistory> histories(Long missionId) {
        return historyRepository.findAllByMissionIdOrderByIdAsc(missionId);
    }

    private long approvalCount(Long missionId) {
        return histories(missionId).stream().filter(row -> row.getActionType() == MissionActionType.COMPLETION_APPROVED).count();
    }

    private List<PointHist> pointHistories(Long childId) {
        return pointHistRepository.findAll(PointHistSpecifications.history(childId, PointHistoryType.ALL, null, null));
    }

    private void assertUnrewarded(FamilyIds family, Long missionId, MissionStatus status, long balance) {
        assertThat(committedMission(missionId).getStatus()).isEqualTo(status);
        assertThat(committedMission(missionId).getCompletedAt()).isNull();
        assertThat(committedPoint(family.child())).isEqualTo(balance);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(character(family).getExp()).isZero();
        assertThat(approvalCount(missionId)).isZero();
    }

    private void assertRewarded(FamilyIds family, Long missionId, long balance, long amount, int exp) {
        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.COMPLETED);
        assertThat(committedPoint(family.child())).isEqualTo(balance);
        assertThat(pointHistories(family.child())).singleElement().satisfies(row -> {
            assertThat(row.getAmount()).isEqualTo(amount);
            assertThat(row.getAfterPoint()).isEqualTo(balance);
            assertThat(row.getReason()).isEqualTo(PointReason.TASK_REWARD);
            assertThat(row.getPointReferenceType()).isEqualTo(PointReferenceType.TASK);
            assertThat(row.getPointReferenceId()).isEqualTo(missionId);
        });
        assertThat(character(family).getExp()).isEqualTo(exp);
        assertThat(approvalCount(missionId)).isEqualTo(1);
    }

    private static void assertError(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
    }

    private List<Throwable> concurrently(Callable<?> first, Callable<?> second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<?>> futures = new ArrayList<>();
        for (Callable<?> task : List.of(first, second)) {
            futures.add(executor.submit(() -> {
                barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return task.call();
            }));
        }
        List<Throwable> errors = new ArrayList<>();
        for (Future<?> future : futures) {
            try {
                future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                errors.add(null);
            } catch (ExecutionException exception) {
                errors.add(exception.getCause());
            }
        }
        return errors;
    }

    private record FamilyIds(Long parent, Long otherParent, Long child) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class EventConfig {
        @Bean Clock clock() { return Clock.system(ZoneId.of("Asia/Seoul")); }
        @Bean CommittedApprovals committedApprovals() { return new CommittedApprovals(); }
    }

    // 실제 푸시는 보내지 않고 운영 리스너와 같은 AFTER_COMMIT 단계에서 승인 이벤트만 수집한다.
    static class CommittedApprovals {
        private final ConcurrentLinkedQueue<Long> missionIds = new ConcurrentLinkedQueue<>();

        @TransactionalEventListener
        public void onMissionEvent(MissionEvent event) {
            if (event.action() == MissionActionType.COMPLETION_APPROVED) {
                missionIds.add(event.missionId());
            }
        }

        long count(Long missionId) {
            return missionIds.stream().filter(missionId::equals).count();
        }
    }
}
