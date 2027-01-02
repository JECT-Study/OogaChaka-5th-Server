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
import com.ject.oogachaka.mission.dto.MissionUpdateRequest;
import com.ject.oogachaka.mission.dto.MissionSearchRequest;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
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
import java.util.concurrent.CountDownLatch;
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

    // 현재 서버의 실제 가족 생성은 자녀 계정까지만 만든다. 별도 생성 API 계약으로 캐릭터를 준비한 뒤 승인한다.
    @Test
    void 실제_가족과_자녀_생성_후_캐릭터를_준비해_승인한다() {
        Long parent = newTransaction().execute(status -> userRepository.save(User.create("부모")).getId());
        var created = familyService.createFamily(parent, new FamilyCreateRequest("자녀", null));
        Long child = created.members().stream().filter(member -> member.familyRole() == FamilyRole.CHILD)
            .findFirst().orElseThrow().userId();
        assertThat(characterRepository.findFirstByUserIdOrderByIdAsc(child)).isEmpty();
        characterService.create(child, "차근이");
        FamilyIds family = new FamilyIds(parent, parent, child);
        Long missionId = verification(family, 30);

        missionService.decideCompletion(parent, missionId, APPROVAL);

        assertRewarded(family, missionId, 30, 30, expProperties.getExpPerMissionMin());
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
        var request = new MissionCreateRequest("책 읽기", null, LocalDate.now().plusDays(1), 100L, null);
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
    @Test
    void 두_부모의_동시_승인은_한_번만_지급한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyIds family = family(100, true);
            Long missionId = verification(family, 30);

            List<Throwable> errors = concurrently(
                () -> missionService.decideCompletion(family.parent(), missionId, APPROVAL),
                () -> missionService.decideCompletion(family.otherParent(), missionId, APPROVAL));

            assertThat(errors).filteredOn(error -> error == null).hasSize(1);
            assertThat(errors).filteredOn(error -> error != null).singleElement()
                .satisfies(error -> assertThat(((BusinessException) error).getErrorCode()).isEqualTo(ErrorCode.MISSION_INVALID_STATUS));
            assertRewarded(family, missionId, 130, 30, expProperties.getExpPerMissionMin());
            assertThat(committedApprovals.count(missionId)).isEqualTo(1);
        }
    }

    // 서로 다른 미션은 각각 완료되고, 같은 자녀의 잔액·경험치가 합산되며 원장의 afterPoint도 연결된다.
    @Test
    void 같은_자녀의_서로_다른_미션을_동시에_승인하면_모두_적립된다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyIds family = family(100, true);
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

    // 예외적 캐릭터 누락은 기존 오류를 전파하고 이미 실행한 포인트 지급까지 롤백한다.
    @ParameterizedTest
    @ValueSource(longs = {0, 30})
    void 캐릭터가_누락되면_부분_지급_없이_승인을_롤백한다(long reward) {
        FamilyIds family = family(100, false);
        Long missionId = verification(family, reward);

        assertError(() -> missionService.decideCompletion(family.parent(), missionId, APPROVAL), ErrorCode.CHARACTER_NOT_FOUND);

        assertThat(committedMission(missionId).getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        assertThat(committedMission(missionId).getCompletedAt()).isNull();
        assertThat(committedPoint(family.child())).isEqualTo(100);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(characterRepository.findFirstByUserIdOrderByIdAsc(family.child())).isEmpty();
        assertThat(approvalCount(missionId)).isZero();
        assertThat(committedApprovals.count(missionId)).isZero();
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

    // 실제 미션 잠금을 먼저 잡은 쪽을 바꾸어 삭제와 첫 사진 인증의 양방향 결과·사진·원장을 검증한다.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 삭제와_첫_인증_경합은_선행_작업을_보호한다(boolean deleteFirst) throws Exception {
        FamilyIds family = family(0, true);
        Long id = todo(family, 37);
        byte[] bytes = getClass().getResourceAsStream("/images/small.png").readAllBytes();
        Runnable proof = () -> missionService.requestCompletion(family.child(), id,
            new MissionCompletionUploadRequest("인증"), new MockMultipartFile("file", "proof.png", "image/png", bytes));
        Runnable delete = () -> missionService.deleteMission(family.parent(), id);
        Throwable failure = runInLockOrder(deleteFirst ? delete : proof, deleteFirst ? proof : delete);
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class, exception ->
            assertThat(exception.getErrorCode()).isEqualTo(deleteFirst ? ErrorCode.MISSION_NOT_FOUND : ErrorCode.MISSION_INVALID_STATUS));
        if (deleteFirst) {
            assertThat(missionRepository.findById(id)).isEmpty();
            assertThat(histories(id)).extracting(MissionHistory::getActionType).containsExactly(MissionActionType.CREATED);
            assertError(() -> missionService.getMission(family.parent(), id), ErrorCode.MISSION_NOT_FOUND);
        } else {
            MissionHistory request = histories(id).get(1);
            assertThat(request.getImageId()).isNotNull();
            assertThat(imageService.getImage(family.parent(), request.getImageId()).content()).containsExactly(bytes);
            missionService.decideCompletion(family.parent(), id, APPROVAL);
            assertRewarded(family, id, 37, 37, expProperties.getExpPerMissionMin());
        }
    }

    // 수정이 먼저면 옛 조건 인증을 거절하고 재조회 후 수락하며, 인증이 먼저면 수정을 거절해 약속을 보존한다.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 수정과_첫_인증_경합은_인증_대상_보상을_고정한다(boolean updateFirst) throws Exception {
        FamilyIds family = family(0, true);
        Long id = todo(family, 37);
        Runnable update = () -> missionService.updateMission(family.parent(), id,
            new MissionUpdateRequest("수정", null, null, MissionCategory.READING, MissionDifficulty.MEDIUM, null));
        MissionCompletionRequest prepared = new MissionCompletionRequest(PROOF.imageUrl(), PROOF.message(), 0L);
        Runnable proof = () -> missionService.requestCompletion(family.child(), id, prepared);
        Throwable failure = runInLockOrder(updateFirst ? update : proof, updateFirst ? proof : update);
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class, exception ->
            assertThat(exception.getErrorCode()).isEqualTo(updateFirst
                ? ErrorCode.MISSION_CONDITIONS_CHANGED : ErrorCode.MISSION_INVALID_STATUS));
        if (updateFirst) {
            assertThat(committedMission(id).getStatus()).isEqualTo(MissionStatus.TODO);
            assertThat(histories(id)).hasSize(1);
            long refreshed = missionService.getMission(family.child(), id).conditionVersion();
            missionService.requestCompletion(family.child(), id,
                new MissionCompletionRequest(PROOF.imageUrl(), PROOF.message(), refreshed));
        }
        missionService.decideCompletion(family.parent(), id, APPROVAL);
        long expected = updateFirst ? 300 : 37;
        assertRewarded(family, id, expected, expected, expProperties.getExpPerMissionMin());
        assertThat(histories(id)).filteredOn(history -> history.getActionType() == MissionActionType.COMPLETION_REQUESTED).hasSize(1);
    }

    // 완료 승인과 수정·삭제가 동시에 실행되어도 첫 인증 이후 변경은 거절되고 보상·사진·이력은 한 번만 유지된다.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 승인과_변경_경합에서_보상과_인증을_보존한다(boolean deleting) throws Exception {
        FamilyIds family = family(0, true);
        Long id = verification(family, 37);
        List<Throwable> failures = concurrently(
            () -> missionService.decideCompletion(family.parent(), id, APPROVAL),
            () -> {
                if (deleting) missionService.deleteMission(family.parent(), id);
                else missionService.updateMission(family.parent(), id,
                    new MissionUpdateRequest("조작", null, null, null, MissionDifficulty.HIGH, null));
                return null;
            });
        assertThat(failures.get(0)).isNull();
        assertThat(failures.get(1)).isInstanceOfSatisfying(BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MISSION_INVALID_STATUS));
        assertRewarded(family, id, 37, 37, expProperties.getExpPerMissionMin());
        assertThat(histories(id).get(1).getImageUrl()).isEqualTo(PROOF.imageUrl());
        assertError(() -> missionService.decideCompletion(family.otherParent(), id, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);
        assertThat(approvalCount(id)).isEqualTo(1);
    }

    // 자녀 제안을 승인한 담당 부모만 삭제하며 삭제 뒤 모든 현행 조회·요청·요약·마감·지연 알림에서 제외된다.
    @Test
    void 삭제_후_목록과_요약_요청_알림에_노출하지_않는다() {
        FamilyIds family = family(0, true);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        Long id = missionService.createMission(family.child(),
            new MissionCreateRequest("제안", null, today, 100L, null)).missionId();
        missionService.decideRegistration(family.parent(), id, APPROVAL);
        assertError(() -> missionService.deleteMission(family.otherParent(), id), ErrorCode.FORBIDDEN);
        missionService.deleteMission(family.parent(), id);

        assertThat(missionService.listMissions(family.parent(), new MissionSearchRequest(today, null), null)).isEmpty();
        assertThat(missionService.getMissionSummary(family.parent(), new MissionSearchRequest(today, null), null).total()).isZero();
        assertThat(missionService.listRegistrationRequests(family.parent(), new MissionSearchRequest(null, null))).isEmpty();
        assertThat(missionService.listCompletionRequests(family.parent(), new MissionSearchRequest(null, null))).isEmpty();
        assertThat(missionService.listMissionsDueToday()).noneMatch(mission -> mission.getId().equals(id));
        assertThat(missionService.findNotificationTarget(id, false)).isEmpty();
        assertThat(missionService.findNotificationTarget(id, true)).isEmpty();
        assertError(() -> missionService.getMission(family.parent(), id), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> missionService.listMissionHistories(family.parent(), id), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> missionService.requestCompletion(family.child(), id, PROOF), ErrorCode.MISSION_NOT_FOUND);
        assertError(() -> missionService.deleteMission(family.parent(), id), ErrorCode.MISSION_NOT_FOUND);
        assertThat(histories(id)).hasSize(2);
        assertThat(committedPoint(family.child())).isZero();
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(character(family).getExp()).isZero();
    }

    // 기존 0점 미션의 제목·분류 수정 뒤 승인해도 금액은 바뀌지 않고 원장 없이 경험치만 한 번 지급한다.
    @Test
    void 기존_영점_수정은_경험치만_지급하는_규칙을_보존한다() {
        FamilyIds family = family(0, true);
        Long id = todo(family, 0);
        missionService.updateMission(family.parent(), id,
            new MissionUpdateRequest("분류만 변경", null, null, MissionCategory.HOBBY, null, 0L));
        missionService.requestCompletion(family.child(), id,
            new MissionCompletionRequest(PROOF.imageUrl(), PROOF.message(), 1L));
        missionService.decideCompletion(family.parent(), id, APPROVAL);
        assertError(() -> missionService.decideCompletion(family.parent(), id, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);
        assertThat(committedMission(id).getRewardPoint()).isZero();
        assertThat(committedMission(id).getDifficulty()).isNull();
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(character(family).getExp()).isEqualTo(expProperties.getExpPerMissionMin());
    }

    // 기존 미결 비표준 제안은 재제안·승인에서 원액을 유지하며 부모가 난이도를 실제 변경할 때만 새 금액으로 확정한다.
    @Test
    void 기존_미결_제안의_금액과_부모_확정을_보존한다() {
        FamilyIds family = family(0, true);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        Long familyId = familyMemberRepository.findByUserId(family.parent()).orElseThrow().getFamilyId();
        Long id = newTransaction().execute(status -> missionRepository.save(Mission.propose(familyId, family.child(),
            "과거 제안", null, today, today.plusDays(1), 37)).getId());
        missionService.decideRegistration(family.parent(), id, REJECTION);
        missionService.resubmitRegistration(family.child(), id,
            new MissionCreateRequest("재제안", null, today.plusDays(1), 37L, null));
        assertThat(committedMission(id).getRewardPoint()).isEqualTo(37);
        missionService.decideRegistration(family.parent(), id, APPROVAL);
        assertThat(committedMission(id).getRewardPoint()).isEqualTo(37);
        assertThat(committedMission(id).getDifficulty()).isNull();
        missionService.updateMission(family.parent(), id,
            new MissionUpdateRequest(null, null, null, null, MissionDifficulty.HIGH, null));
        assertThat(committedMission(id).getRewardPoint()).isEqualTo(500);
        assertThat(pointHistories(family.child())).isEmpty();
    }

    private Throwable runInLockOrder(Runnable first, Runnable second) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        Future<?> future = newTransaction().execute(status -> {
            first.run();
            Future<?> result = executor.submit(() -> {
                started.countDown();
                second.run();
            });
            try {
                assertThat(started.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
                // 선행 트랜잭션이 커밋되기 전 후행 요청이 실제로 대기해야 하며 조기 성공·실패 모두 회귀다.
                assertThatThrownBy(() -> result.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
            return result;
        });
        try {
            future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException exception) {
            return exception.getCause();
        }
    }

    // 과거 이관 등으로 삭제 표식과 인증 사진이 함께 있는 행도 원본 사진과 이력은 남기고 네이티브 이미지 권한 조회에서 제외한다.
    @Test
    void 삭제_표식이_있는_과거_사진은_이미지_권한_조회에서도_제외한다() throws Exception {
        FamilyIds family = family(0, true);
        Long id = todo(family, 100);
        byte[] bytes = getClass().getResourceAsStream("/images/small.png").readAllBytes();
        missionService.requestCompletion(family.child(), id, new MissionCompletionUploadRequest("사진"),
            new MockMultipartFile("file", "proof.png", "image/png", bytes));
        String imageId = histories(id).get(1).getImageId();
        new org.springframework.jdbc.core.JdbcTemplate(dataSource)
            .update("UPDATE mission SET deleted_at = NOW() WHERE id = ?", id);
        assertError(() -> imageService.getImage(family.parent(), imageId), ErrorCode.RESOURCE_NOT_FOUND);
        assertError(() -> imageService.getImage(family.child(), imageId), ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(histories(id).get(1).getImageId()).isEqualTo(imageId);
    }

    // 전송 판단 뒤 삭제되면 이미 반환한 데이터는 남지만 삭제 커밋 이후의 이벤트·마감 판단에서는 모두 제외된다.
    @Test
    void 삭제_전후_알림_판단_경계를_구분한다() {
        FamilyIds family = family(0, true);
        Long id = todo(family, 100);
        missionService.updateMission(family.parent(), id, new MissionUpdateRequest(null, null,
            LocalDate.now(ZoneId.of("Asia/Seoul")), null, null, null));
        var target = missionService.findNotificationTarget(id, true).orElseThrow();
        missionService.deleteMission(family.parent(), id);
        assertThat(target.missionId()).isEqualTo(id);
        assertThat(missionService.findNotificationTarget(id, true)).isEmpty();
        assertThat(missionService.findNotificationTarget(id, false)).isEmpty();
        assertThat(missionRepository.findById(id)).isEmpty();
    }

    // 알림 데이터를 반환한 뒤 가짜 전송이 멈춰 있어도 트랜잭션·연결을 점유하지 않고 다른 연결의 자녀 인증이 먼저 완료된다.
    @Test
    void 알림_조회_후_연결을_반환해_지연_전송이_인증을_막지_않는다() throws Exception {
        FamilyIds family = family(0, true);
        Long id = todo(family, 100);
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> notification = executor.submit(() -> {
            assertThat(missionService.findNotificationTarget(id, false)).isPresent();
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            sending.countDown();
            try {
                assertThat(release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        });
        try {
            assertThat(sending.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(dataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class).getHikariPoolMXBean().getActiveConnections()).isZero();
            executor.submit(() -> missionService.requestCompletion(family.child(), id, PROOF))
                .get(2, TimeUnit.SECONDS);
            assertThat(notification.isDone()).isFalse();
            assertThat(committedMission(id).getStatus()).isEqualTo(MissionStatus.VERIFICATION_REQUESTED);
        } finally {
            release.countDown();
            notification.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }

    // 자녀가 하 난이도로 제안해도 승인 부모가 상으로 확정하면 저장된 500점만 완료 승인 때 한 번 지급한다.
    @Test
    void 부모가_제안_난이도를_확정하고_완료에만_지급한다() {
        FamilyIds family = family(0, true);
        Long id = missionService.createMission(family.child(), new MissionCreateRequest("제안", null,
            LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1), null, null, MissionCategory.READING,
            MissionDifficulty.LOW)).missionId();
        missionService.decideRegistration(family.parent(), id, new MissionDecisionRequest(true, null, MissionDifficulty.HIGH));
        assertThat(committedMission(id).getRewardPoint()).isEqualTo(500);
        assertThat(committedMission(id).getCategory()).isEqualTo(MissionCategory.READING);
        assertThat(committedMission(id).getAssignedParentId()).isEqualTo(family.parent());
        assertThat(pointHistories(family.child())).isEmpty();
        missionService.requestCompletion(family.child(), id,
            new MissionCompletionRequest(PROOF.imageUrl(), PROOF.message(), 1L));
        missionService.decideCompletion(family.parent(), id, APPROVAL);
        assertRewarded(family, id, 500, 500, expProperties.getExpPerMissionMin());
        assertError(() -> missionService.decideCompletion(family.parent(), id, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);
    }

    // 실제 DB에서 두 인증 경로의 옛 버전·누락 거절이 사진·이력·잔액을 보존하고 최신 재시도만 수락되는지 확인한다.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 조건_충돌은_사진을_남기지_않고_재확인_후_재도전한다(boolean upload) throws Exception {
        FamilyIds family = family(0, true);
        Long id = todo(family, 37);
        byte[] bytes = getClass().getResourceAsStream("/images/small.png").readAllBytes();
        var file = new MockMultipartFile("file", "proof.png", "image/png", bytes);
        missionService.updateMission(family.parent(), id, new MissionUpdateRequest("새 조건", null, null, null, null, null));
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        Long photos = jdbc.queryForObject("SELECT COUNT(*) FROM image_file", Long.class);
        java.util.function.Consumer<Long> submit = version -> {
            if (upload) missionService.requestCompletion(family.child(), id,
                new MissionCompletionUploadRequest("인증", version), file);
            else missionService.requestCompletion(family.child(), id,
                new MissionCompletionRequest(PROOF.imageUrl(), "인증", version));
        };
        for (Long stale : java.util.Arrays.asList(null, 0L)) {
            assertError(() -> submit.accept(stale), ErrorCode.MISSION_CONDITIONS_CHANGED);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM image_file", Long.class)).isEqualTo(photos);
        assertThat(histories(id)).hasSize(1);
        assertThat(committedMission(id).getStatus()).isEqualTo(MissionStatus.TODO);
        assertThat(pointHistories(family.child())).isEmpty();
        assertThat(committedPoint(family.child())).isZero();
        assertThat(character(family).getExp()).isZero();
        long refreshed = missionService.getMission(family.child(), id).conditionVersion();
        submit.accept(refreshed);
        missionService.decideCompletion(family.parent(), id, REJECTION);
        int historyCount = histories(id).size();
        Long retainedPhotos = jdbc.queryForObject("SELECT COUNT(*) FROM image_file", Long.class);
        assertError(() -> submit.accept(0L), ErrorCode.MISSION_CONDITIONS_CHANGED);
        assertThat(histories(id)).hasSize(historyCount);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM image_file", Long.class)).isEqualTo(retainedPhotos);
        submit.accept(refreshed);
        missionService.decideCompletion(family.parent(), id, APPROVAL);
        assertRewarded(family, id, 37, 37, expProperties.getExpPerMissionMin());
        assertError(() -> missionService.decideCompletion(family.parent(), id, APPROVAL), ErrorCode.MISSION_INVALID_STATUS);
        assertThat(approvalCount(id)).isEqualTo(1);
    }

    private Long todo(FamilyIds family, long reward) {
        // 신규 입력 검증과 구분하여 기존 0점·비표준 약속 금액의 지급 회귀를 실제 DB에 준비한다.
        return newTransaction().execute(status -> {
            Long familyId = familyMemberRepository.findByUserId(family.parent()).orElseThrow().getFamilyId();
            Mission mission = missionRepository.save(Mission.create(familyId, family.parent(), family.child(),
                "책 읽기", null, LocalDate.now(), LocalDate.now().plusDays(1), reward));
            historyRepository.save(MissionHistory.create(mission.getId(), family.parent(), MissionActionType.CREATED, null, null));
            return mission.getId();
        });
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
