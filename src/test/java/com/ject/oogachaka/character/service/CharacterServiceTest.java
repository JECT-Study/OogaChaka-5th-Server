package com.ject.oogachaka.character.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.character.config.CharacterExpProperties;
import com.ject.oogachaka.character.config.CharacterGachaProperties;
import com.ject.oogachaka.character.dto.CharacterGachaResponse;
import com.ject.oogachaka.character.dto.CharacterPurchaseResponse;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.entity.CharacterInventory;
import com.ject.oogachaka.character.entity.CharacterItem;
import com.ject.oogachaka.character.enums.EquipSlot;
import com.ject.oogachaka.character.enums.GrowthStage;
import com.ject.oogachaka.character.repository.CharacterEquipmentRepository;
import com.ject.oogachaka.character.repository.CharacterInventoryRepository;
import com.ject.oogachaka.character.repository.CharacterItemRepository;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.idempotency.IdempotencyService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.service.PointLedgerEntry;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import org.hibernate.LockMode;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 캐릭터 생성, 경험치 진화, 장착과 소품 1회 구매·가챠 뽑기를 검증한다. 저장소와 포인트 서비스, EntityManager·Hibernate 세션은 목 객체다.
 * 실제 MySQL 잠금·스냅샷 동작은 CharacterConcurrencyIntegrationTest가 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class CharacterServiceTest {

    private static final String IDEMPOTENCY_KEY = "11111111-1111-1111-1111-111111111111";

    @Mock
    private CharacterRepository characterRepository;
    @Mock
    private CharacterInventoryRepository characterInventoryRepository;
    @Mock
    private CharacterEquipmentRepository characterEquipmentRepository;
    @Mock
    private CharacterItemRepository characterItemRepository;
    @Mock
    private PointService pointService;
    @Mock
    private UserService userService;
    @Mock
    private FamilyService familyService;
    @Mock
    private IdempotencyService idempotencyService;
    @Mock
    private EntityManager entityManager;
    @Mock
    private ChildCharacterInitializer childCharacterInitializer;
    @Mock
    private SessionImplementor session;
    @Mock
    private PersistenceContext persistenceContext;
    @Mock
    private EntityEntry entityEntry;
    @Mock
    private EntityPersister persister;

    private CharacterService characterService;
    private CharacterGachaProperties gachaProperties;

    /** 다음 nextInt(origin, bound)·nextInt(bound)가 돌려줄 값. null이면 상한(bound - 1)을 고른다. */
    private Integer nextRoll;

    /** 미션 경험치·가챠 추첨을 테스트가 고정한다. 범위 밖 값을 돌려주지 않도록 origin~bound-1로 자른다. */
    private final RandomGenerator fixedRandom = new RandomGenerator() {
        @Override
        public long nextLong() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int nextInt(int origin, int bound) {
            int value = nextRoll == null ? bound - 1 : nextRoll;
            return Math.max(origin, Math.min(bound - 1, value));
        }

        @Override
        public int nextInt(int bound) {
            return nextInt(0, bound);
        }
    };

    @BeforeEach
    void setUp() {
        gachaProperties = new CharacterGachaProperties();
        characterService = new CharacterService(characterRepository, characterInventoryRepository, characterEquipmentRepository,
            characterItemRepository, pointService, userService, familyService, idempotencyService, new CharacterExpProperties(),
            gachaProperties, fixedRandom, entityManager, childCharacterInitializer);
    }

    // 자녀의 첫 캐릭터는 알과 경험치 0으로 만든다.
    @Test
    void 알을_생성한다() {
        child();
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of());
        when(characterRepository.save(any(Character.class))).thenAnswer(invocation -> {
            Character character = invocation.getArgument(0);
            ReflectionTestUtils.setField(character, "id", 101L);
            return character;
        });

        var response = characterService.create(3L, "  차근이  ");

        assertThat(response.characterId()).isEqualTo(101L);
        assertThat(response.name()).isEqualTo("차근이");
        assertThat(response.growthStage()).isEqualTo("EGG");
        assertThat(response.exp()).isZero();
        assertThat(response.hatchedAt()).isNull();
    }

    // 이미 캐릭터가 있으면 새로 만들지 않는다.
    @Test
    void 캐릭터가_있으면_다시_만들지_않는다() {
        child();
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(character(0, GrowthStage.EGG)));

        assertThatThrownBy(() -> characterService.create(3L, "차근이"))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.CHARACTER_ALREADY_EXISTS);
        verify(characterRepository, never()).save(any());
    }

    // 부모와 공백 이름은 캐릭터를 만들지 않는다.
    @Test
    void 부모이거나_이름이_잘못되면_거절한다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        assertThatThrownBy(() -> characterService.create(1L, "차근이"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.FORBIDDEN);

        child();
        assertThatThrownBy(() -> characterService.create(3L, " "))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_CHARACTER_NAME);
        assertThatThrownBy(() -> characterService.create(3L, "가".repeat(31)))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_CHARACTER_NAME);
    }

    // 설정 경험치가 알 임계값을 넘으면 부화 시각을 남기고 진화로 표시한다. JVM이 KST여도 부화 시각은 UTC다.
    // 사용자 행을 잠근 뒤 캐릭터도 잠금 조회로 읽어 동시에 올린 경험치를 덮어쓰지 않는다.
    @Test
    void 미션_경험치가_임계값을_넘으면_부화한다() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        try {
            Character character = character(50, GrowthStage.EGG);
            when(userService.lockUser(3L)).thenReturn(User.create("차카"));
            givenManagedCharacter(null);
            when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(character));
            nextRoll = 10;

            ExpIncreaseResult result = characterService.grantMissionExp(3L);

            assertThat(result.previousStage()).isEqualTo(GrowthStage.EGG);
            assertThat(result.growthStage()).isEqualTo(GrowthStage.BABY);
            assertThat(result.exp()).isEqualTo(60);
            assertThat(result.evolved()).isTrue();
            assertThat(result.hatchedAt()).isCloseTo(LocalDateTime.now(ZoneOffset.UTC), within(5, ChronoUnit.SECONDS));
            assertThat(character.getHatchedAt()).isEqualTo(result.hatchedAt());
            var order = inOrder(userService, characterRepository);
            order.verify(userService).lockUser(3L);
            order.verify(characterRepository).findByUserIdForUpdate(3L);
            verify(characterRepository, never()).findFirstByUserIdOrderByIdAsc(any());
        } finally {
            TimeZone.setDefault(original);
        }
    }

    // 미션 경험치는 설정 범위 8~12 안에서만 지급되고, 난수가 양끝을 고르면 8과 12가 그대로 더해진다.
    @Test
    void 미션_경험치는_8에서_12_사이로_지급한다() {
        Character egg = character(0, GrowthStage.EGG);
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(egg));

        nextRoll = Integer.MIN_VALUE;
        assertThat(characterService.grantMissionExp(3L).exp()).isEqualTo(8);
        nextRoll = Integer.MAX_VALUE;
        assertThat(characterService.grantMissionExp(3L).exp()).isEqualTo(20);
        nextRoll = 10;
        assertThat(characterService.grantMissionExp(3L).exp()).isEqualTo(30);
    }

    // 실제 난수로 여러 번 지급해도 한 번에 더해지는 양은 8~12다.
    @Test
    void 실제_난수로도_미션_경험치는_범위를_벗어나지_않는다() {
        characterService = new CharacterService(characterRepository, characterInventoryRepository, characterEquipmentRepository,
            characterItemRepository, pointService, userService, familyService, idempotencyService, new CharacterExpProperties(),
            new CharacterGachaProperties(), RandomGenerator.getDefault(), entityManager, childCharacterInitializer);
        Character egg = character(0, GrowthStage.EGG);
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(egg));

        int before = 0;
        for (int i = 0; i < 200; i++) {
            int after = characterService.grantMissionExp(3L).exp();
            assertThat(after - before).isBetween(8, 12);
            before = after;
        }
    }

    // 임계값 바로 아래는 단계를 유지하고, 임계값에 닿는 순간 다음 단계가 된다(59→60, 259→260, 599→600).
    @ParameterizedTest
    @CsvSource({
        "58, EGG, 1, EGG",
        "59, EGG, 1, BABY",
        "258, BABY, 1, BABY",
        "259, BABY, 1, JUVENILE",
        "598, JUVENILE, 1, JUVENILE",
        "599, JUVENILE, 1, ADULT"
    })
    void 임계값에_닿으면_다음_단계가_된다(int exp, GrowthStage stage, int amount, GrowthStage expected) {
        Character character = character(exp, stage);
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(character));

        ExpIncreaseResult result = characterService.increaseExp(3L, amount);

        assertThat(result.exp()).isEqualTo(exp + amount);
        assertThat(result.growthStage()).isEqualTo(expected);
        assertThat(result.evolved()).isEqualTo(stage != expected);
        assertThat(character.getGrowthStage()).isEqualTo(expected);
    }

    // 한 번에 여러 임계값을 넘어도 도착한 누적 경험치의 단계가 된다(0+260 → JUVENILE, 50+550 → ADULT).
    @ParameterizedTest
    @CsvSource({
        "0, 260, JUVENILE",
        "50, 550, ADULT",
        "0, 600, ADULT"
    })
    void 한_번에_여러_단계를_넘으면_도착한_단계가_된다(int exp, int amount, GrowthStage expected) {
        Character egg = character(exp, GrowthStage.EGG);
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(egg));

        ExpIncreaseResult result = characterService.increaseExp(3L, amount);

        assertThat(result.previousStage()).isEqualTo(GrowthStage.EGG);
        assertThat(result.growthStage()).isEqualTo(expected);
        assertThat(result.evolved()).isTrue();
        assertThat(result.hatchedAt()).isNotNull();
    }

    // 한 번에 여러 단계를 넘어도 최종 단계와 부화 시각만 맞춘다. 성체는 600을 넘어(900) 더 올라도 진화하지 않는다.
    @Test
    void 여러_단계를_넘기거나_성체면_단계를_유지한다() {
        Character egg = character(0, GrowthStage.EGG);
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(egg));
        ExpIncreaseResult jumped = characterService.increaseExp(3L, 600);
        assertThat(jumped.growthStage()).isEqualTo(GrowthStage.ADULT);
        assertThat(jumped.evolved()).isTrue();
        assertThat(jumped.hatchedAt()).isNotNull();

        ExpIncreaseResult stayed = characterService.increaseExp(3L, 300);
        assertThat(stayed.exp()).isEqualTo(900);
        assertThat(stayed.growthStage()).isEqualTo(GrowthStage.ADULT);
        assertThat(stayed.evolved()).isFalse();
        assertThat(stayed.hatchedAt()).isEqualTo(jumped.hatchedAt());
    }

    // 캐릭터가 없으면 경험치를 올리지 않는다.
    @Test
    void 캐릭터가_없으면_경험치를_올리지_않는다() {
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of());

        assertThatThrownBy(() -> characterService.increaseExp(3L, 50))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.CHARACTER_NOT_FOUND);
    }

    // 같은 트랜잭션에서 잠그지 않고 읽어 둔 깨끗한 캐릭터(0)는 잠금 조회가 필드를 다시 채우지 않으므로,
    // flush 없이 잠금과 함께 다시 읽어 다른 트랜잭션이 커밋한 경험치(50)에 더한다.
    @Test
    void 읽어_둔_깨끗한_캐릭터는_flush_없이_잠금과_함께_다시_읽어_최신_경험치에_더한다() {
        Character character = character(0, GrowthStage.EGG);
        givenManagedCharacter(character);
        givenEntry(character, LockMode.READ, null);
        doAnswer(invocation -> {
            character.applyGrowth(50, GrowthStage.EGG, null);
            return null;
        }).when(entityManager).refresh(character, LockModeType.PESSIMISTIC_WRITE);

        ExpIncreaseResult result = characterService.increaseExp(3L, 50);

        assertThat(result.exp()).isEqualTo(100);
        assertThat(result.growthStage()).isEqualTo(GrowthStage.BABY);
        assertThat(character.getExp()).isEqualTo(100);
        var order = inOrder(userService, entityManager);
        order.verify(userService).lockUser(3L);
        order.verify(entityManager).refresh(character, LockModeType.PESSIMISTIC_WRITE);
        verify(entityManager, never()).flush();
        verify(entityManager, never()).lock(any(), any(LockModeType.class));
        verify(characterRepository, never()).findByUserIdForUpdate(any());
    }

    // 잠그지 않고 읽은 뒤 아직 flush하지 않은 변경(경험치 30)이 있으면 refresh로 지우지 않고 행 잠금만 잡아 이어서 더한다.
    @Test
    void 반영_전_변경이_있는_캐릭터는_다시_읽지_않고_행만_잠가_합산한다() {
        Character character = character(30, GrowthStage.EGG);
        givenManagedCharacter(character);
        givenEntry(character, LockMode.READ, new int[] {0});

        ExpIncreaseResult result = characterService.increaseExp(3L, 20);

        assertThat(result.exp()).isEqualTo(50);
        assertThat(character.getExp()).isEqualTo(50);
        verify(entityManager).lock(character, LockModeType.PESSIMISTIC_WRITE);
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
        verify(entityManager, never()).flush();
        verify(characterRepository, never()).findByUserIdForUpdate(any());
    }

    // 이 트랜잭션에서 이미 행 잠금을 가진 캐릭터는 다시 읽지도, 변경 여부를 검사하지도 않고 현재 값(30)에 더한다.
    // 잠금 조회(PESSIMISTIC_WRITE·PESSIMISTIC_FORCE_INCREMENT)뿐 아니라 UPDATE를 실행한 캐릭터(WRITE)도 잠긴 것이다.
    @ParameterizedTest
    @EnumSource(value = LockMode.class, names = {"WRITE", "PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"})
    void 이미_잠근_캐릭터는_다시_읽지_않고_현재_값에_더한다(LockMode lockMode) {
        Character character = character(30, GrowthStage.EGG);
        givenManagedCharacter(character);
        when(entityEntry.getLockMode()).thenReturn(lockMode);

        assertThat(characterService.increaseExp(3L, 20).exp()).isEqualTo(50);
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
        verify(entityManager, never()).lock(any(), any(LockModeType.class));
        verify(entityManager, never()).flush();
        verify(characterRepository, never()).findByUserIdForUpdate(any());
        verify(persister, never()).findDirty(any(), any(), any(), any());
    }

    // 판매가 중지된 소품도 보유자면 슬롯에 장착한다. 슬롯이 다르면 거절한다.
    @Test
    void 판매_중지_소품도_맞는_슬롯에_장착한다() {
        child();
        Character character = character(0, GrowthStage.EGG);
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character));
        CharacterItem item = item(false);
        CharacterInventory inventory = CharacterInventory.create(3L, 201L);
        ReflectionTestUtils.setField(inventory, "id", 501L);
        when(characterInventoryRepository.findById(501L)).thenReturn(Optional.of(inventory));
        when(characterItemRepository.findById(201L)).thenReturn(Optional.of(item));
        when(characterEquipmentRepository.findByCharacterIdAndEquipSlot(101L, EquipSlot.HEAD)).thenReturn(Optional.empty());
        when(characterEquipmentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var equipped = characterService.equip(3L, "head", 501L);

        assertThat(equipped.equipSlot()).isEqualTo("HEAD");
        assertThat(equipped.inventoryId()).isEqualTo(501L);
        assertThatThrownBy(() -> characterService.equip(3L, "BODY", 501L))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.EQUIP_SLOT_MISMATCH);
    }

    // 다른 사용자의 인벤토리는 장착하지 않는다. 빈 슬롯 해제는 행 삭제로 끝난다.
    @Test
    void 다른_사용자_소품은_거절하고_해제는_삭제한다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        CharacterInventory others = CharacterInventory.create(9L, 201L);
        ReflectionTestUtils.setField(others, "id", 501L);
        when(characterInventoryRepository.findById(501L)).thenReturn(Optional.of(others));

        assertThatThrownBy(() -> characterService.equip(3L, "HEAD", 501L))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.FORBIDDEN);

        characterService.unequip(3L, "HEAD");
        verify(characterEquipmentRepository).deleteByCharacterIdAndEquipSlot(101L, EquipSlot.HEAD);
    }

    // 구매는 포인트를 차감하고 인벤토리를 만든 뒤 같은 소품은 다시 사지 못한다.
    // 사용자 행 잠금은 멱등 기록 조회보다 먼저 잡는다.
    @Test
    void 소품은_한_번만_구매한다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        CharacterItem item = item(true);
        when(characterItemRepository.findById(201L)).thenReturn(Optional.of(item));
        CharacterInventory owned = CharacterInventory.create(3L, 201L);
        when(characterInventoryRepository.findByUserIdAndCharacterItemIdForUpdate(3L, 201L))
            .thenReturn(List.of(), List.of(owned));
        when(characterInventoryRepository.save(any(CharacterInventory.class))).thenAnswer(invocation -> {
            CharacterInventory inventory = invocation.getArgument(0);
            ReflectionTestUtils.setField(inventory, "id", 501L);
            return inventory;
        });
        when(pointService.spend(3L, 300, PointReason.CHARACTER_PURCHASE, PointReferenceType.CHARACTER, 501L))
            .thenReturn(new PointLedgerEntry(9L, -300, 700, PointReason.CHARACTER_PURCHASE, PointReferenceType.CHARACTER, 501L));
        when(idempotencyService.execute(eq(3L), eq(CharacterService.PURCHASE_SCOPE), any(), any(), eq(CharacterPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<CharacterPurchaseResponse>>getArgument(5).get());

        CharacterPurchaseResponse purchased = characterService.purchase(3L, 201L, 300L, IDEMPOTENCY_KEY);

        assertThat(purchased.inventoryId()).isEqualTo(501L);
        assertThat(purchased.spentPoints()).isEqualTo(300);
        assertThat(purchased.remainingPoints()).isEqualTo(700);
        assertThatThrownBy(() -> characterService.purchase(3L, 201L, 300L, "22222222-2222-2222-2222-222222222222"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.ITEM_ALREADY_OWNED);
        var order = inOrder(userService, idempotencyService);
        order.verify(userService).lockUser(3L);
        order.verify(idempotencyService).execute(eq(3L), eq(CharacterService.PURCHASE_SCOPE), eq(IDEMPOTENCY_KEY), any(),
            eq(CharacterPurchaseResponse.class), any());
    }

    // flush 전에 응답을 만들면 updatedAt이 이전 값으로 남는다.
    // 모든 열을 UPDATE하므로 성장 결과를 덮어쓰지 않도록 사용자 행을 잠근 뒤 캐릭터도 잠금 조회로 읽는다.
    @Test
    void 이름_변경_응답은_flush_이후_시각을_반환한다() {
        child();
        Character character = character(0, GrowthStage.EGG);
        ReflectionTestUtils.setField(character, "updatedAt", LocalDateTime.parse("2026-10-01T00:00:00"));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        givenManagedCharacter(null);
        when(characterRepository.findByUserIdForUpdate(3L)).thenReturn(List.of(character));
        when(characterRepository.saveAndFlush(character)).thenAnswer(invocation -> {
            ReflectionTestUtils.setField(character, "updatedAt", LocalDateTime.parse("2026-10-31T15:30:00"));
            return character;
        });

        var response = characterService.rename(3L, "우가");

        assertThat(response.name()).isEqualTo("우가");
        assertThat(response.updatedAt()).isEqualTo(OffsetDateTime.parse("2026-10-31T15:30:00Z"));
        var order = inOrder(userService, characterRepository);
        order.verify(userService).lockUser(3L);
        order.verify(characterRepository).findByUserIdForUpdate(3L);
        order.verify(characterRepository).saveAndFlush(character);
        verify(characterRepository, never()).findFirstByUserIdOrderByIdAsc(any());
    }

    // 화면 가격과 서버 가격이 다르면 차감하지 않는다.
    @Test
    void 가격이_바뀌면_구매하지_않는다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        when(characterItemRepository.findById(201L)).thenReturn(Optional.of(item(true)));
        when(idempotencyService.execute(any(), any(), any(), any(), eq(CharacterPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<CharacterPurchaseResponse>>getArgument(5).get());

        assertThatThrownBy(() -> characterService.purchase(3L, 201L, 100L, IDEMPOTENCY_KEY))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.PRICE_CHANGED);
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
    }

    // 보유한 201을 빼고 판매 중인 [202, 203] 중 난수 인덱스 1인 203을 뽑는다. 인벤토리를 만든 뒤 그 ID를 참조로 가챠 가격 100을 차감한다.
    // 멱등 키가 없으면 멱등 기록 없이 바로 뽑고, 보유 소품 조회는 사용자 행 잠금 뒤에 한다.
    @Test
    void 가챠는_보유하지_않은_판매_중_소품에서_뽑아_지급하고_가격만큼_차감한다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(characterInventoryRepository.findByUserIdForUpdate(3L)).thenReturn(owned(201L));
        when(characterItemRepository.findByActiveTrueOrderByIdAsc())
            .thenReturn(List.of(item(201L, EquipSlot.HEAD), item(202L, EquipSlot.BODY), item(203L, EquipSlot.ACCESSORY)));
        givenSavedInventory(501L);
        when(pointService.spend(3L, 100, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L))
            .thenReturn(new PointLedgerEntry(9L, -100, 400, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L));
        nextRoll = 1;

        CharacterGachaResponse drawn = characterService.draw(3L, null);

        assertThat(drawn.inventoryId()).isEqualTo(501L);
        assertThat(drawn.itemId()).isEqualTo(203L);
        assertThat(drawn.name()).isEqualTo("소품203");
        assertThat(drawn.equipSlot()).isEqualTo(EquipSlot.ACCESSORY);
        assertThat(drawn.spentPoints()).isEqualTo(100);
        assertThat(drawn.remainingPoints()).isEqualTo(400);
        assertThat(drawn.drawnAt().getOffset()).isEqualTo(ZoneOffset.UTC);
        ArgumentCaptor<CharacterInventory> saved = ArgumentCaptor.forClass(CharacterInventory.class);
        verify(characterInventoryRepository).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(3L);
        assertThat(saved.getValue().getCharacterItemId()).isEqualTo(203L);
        var order = inOrder(userService, characterInventoryRepository, pointService);
        order.verify(userService).lockUser(3L);
        order.verify(characterInventoryRepository).findByUserIdForUpdate(3L);
        order.verify(characterInventoryRepository).save(any(CharacterInventory.class));
        order.verify(pointService).spend(3L, 100, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L);
        verify(idempotencyService, never()).execute(any(), any(), any(), any(), any(), any());
    }

    // 판매 중인 소품이 없거나 모두 보유했으면 409 NO_DRAWABLE_CHARACTER_ITEM이고, 인벤토리 저장과 포인트 차감을 하지 않는다.
    @Test
    void 뽑을_소품이_없으면_차감하지_않고_거절한다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(characterInventoryRepository.findByUserIdForUpdate(3L)).thenReturn(owned(201L, 202L));
        when(characterItemRepository.findByActiveTrueOrderByIdAsc())
            .thenReturn(List.of(), List.of(item(201L, EquipSlot.HEAD), item(202L, EquipSlot.BODY)));

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> characterService.draw(3L, null))
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.NO_DRAWABLE_CHARACTER_ITEM);
        }
        verify(characterInventoryRepository, never()).save(any());
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
    }

    // 포인트 서비스가 잔액 부족을 던지면 성공 응답으로 바꾸지 않고 INSUFFICIENT_POINTS를 그대로 전파한다.
    // 먼저 저장한 인벤토리의 실제 롤백은 목으로 확인할 수 없고 CharacterConcurrencyIntegrationTest가 MySQL에서 검증한다.
    @Test
    void 포인트가_부족하면_잔액_부족을_전파한다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(characterInventoryRepository.findByUserIdForUpdate(3L)).thenReturn(List.of());
        when(characterItemRepository.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(item(201L, EquipSlot.HEAD)));
        givenSavedInventory(501L);
        when(pointService.spend(3L, 100, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L))
            .thenThrow(new BusinessException(ErrorCode.INSUFFICIENT_POINTS));

        assertThatThrownBy(() -> characterService.draw(3L, null))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
    }

    // 부모는 사용자 행을 잠그기 전에 403이고, 캐릭터가 없는 자녀는 후보를 조회하거나 차감하지 않고 404다.
    @Test
    void 부모이거나_캐릭터가_없으면_뽑지_않는다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        assertThatThrownBy(() -> characterService.draw(1L, null))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.FORBIDDEN);
        verify(userService, never()).lockUser(any());

        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> characterService.draw(3L, null))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.CHARACTER_NOT_FOUND);
        verify(characterItemRepository, never()).findByActiveTrueOrderByIdAsc();
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
    }

    // 멱등 키를 보내면 앞뒤 공백을 뺀 UUID와 상수 지문을 요청 내용으로 멱등 기록에 맡기고, 사용자 행 잠금은 그보다 먼저 잡는다.
    @Test
    void 멱등_키가_있으면_잠근_뒤_멱등_기록으로_실행한다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(characterInventoryRepository.findByUserIdForUpdate(3L)).thenReturn(List.of());
        when(characterItemRepository.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(item(201L, EquipSlot.HEAD)));
        givenSavedInventory(501L);
        when(pointService.spend(3L, 100, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L))
            .thenReturn(new PointLedgerEntry(9L, -100, 0, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L));
        when(idempotencyService.execute(eq(3L), eq(CharacterService.GACHA_SCOPE), eq(IDEMPOTENCY_KEY), eq(CharacterService.GACHA_FINGERPRINT),
            eq(CharacterGachaResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<CharacterGachaResponse>>getArgument(5).get());

        CharacterGachaResponse drawn = characterService.draw(3L, " " + IDEMPOTENCY_KEY + " ");

        assertThat(drawn.itemId()).isEqualTo(201L);
        var order = inOrder(userService, idempotencyService);
        order.verify(userService).lockUser(3L);
        order.verify(idempotencyService).execute(eq(3L), eq(CharacterService.GACHA_SCOPE), eq(IDEMPOTENCY_KEY), eq(CharacterService.GACHA_FINGERPRINT),
            eq(CharacterGachaResponse.class), any());
    }

    // 같은 멱등 키의 재요청은 배포 중이나 뒤에 가챠 가격 설정이 바뀌어도 지문이 같아 충돌하지 않고 최초 응답(당시 차감 100)을 그대로 받는다.
    // 멱등 기록은 실제 IdempotencyService처럼 지문이 다르면 IDEMPOTENCY_KEY_CONFLICT, 같으면 저장된 응답을 돌려주는 가짜로 둔다.
    @Test
    void 가챠_가격이_바뀌어도_같은_멱등_키의_재요청은_최초_응답을_돌려준다() {
        child();
        when(characterRepository.findFirstByUserIdOrderByIdAsc(3L)).thenReturn(Optional.of(character(0, GrowthStage.EGG)));
        when(characterInventoryRepository.findByUserIdForUpdate(3L)).thenReturn(List.of());
        when(characterItemRepository.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(item(201L, EquipSlot.HEAD)));
        givenSavedInventory(501L);
        when(pointService.spend(3L, 100, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L))
            .thenReturn(new PointLedgerEntry(9L, -100, 400, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L));
        Map<String, String> fingerprints = new HashMap<>();
        Map<String, Object> responses = new HashMap<>();
        when(idempotencyService.execute(eq(3L), eq(CharacterService.GACHA_SCOPE), eq(IDEMPOTENCY_KEY), any(),
            eq(CharacterGachaResponse.class), any()))
            .thenAnswer(invocation -> {
                String fingerprint = invocation.getArgument(3);
                String stored = fingerprints.get(IDEMPOTENCY_KEY);
                if (stored != null) {
                    if (!stored.equals(fingerprint)) {
                        throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
                    }
                    return responses.get(IDEMPOTENCY_KEY);
                }
                Object result = invocation.<Supplier<CharacterGachaResponse>>getArgument(5).get();
                fingerprints.put(IDEMPOTENCY_KEY, fingerprint);
                responses.put(IDEMPOTENCY_KEY, result);
                return result;
            });

        CharacterGachaResponse first = characterService.draw(3L, IDEMPOTENCY_KEY);
        gachaProperties.setPrice(150L);
        CharacterGachaResponse replayed = characterService.draw(3L, IDEMPOTENCY_KEY);

        assertThat(replayed).isEqualTo(first);
        assertThat(replayed.spentPoints()).isEqualTo(100);
        verify(characterInventoryRepository).save(any(CharacterInventory.class));
        verify(pointService).spend(3L, 100, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, 501L);
        verify(pointService, never()).spend(any(), eq(150L), any(), any(), any());
        verify(idempotencyService, times(2)).execute(eq(3L), eq(CharacterService.GACHA_SCOPE),
            eq(IDEMPOTENCY_KEY), eq(CharacterService.GACHA_FINGERPRINT), eq(CharacterGachaResponse.class), any());
    }

    // 멱등 키를 보냈는데 비어 있거나 UUID가 아니면 키 없는 새 뽑기로 처리하지 않고 400 INVALID_REQUEST다.
    @Test
    void 잘못된_멱등_키는_뽑지_않고_거절한다() {
        child();
        for (String key : List.of("", "  ", "not-a-uuid")) {
            assertThatThrownBy(() -> characterService.draw(3L, key))
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
        }
        verify(userService, never()).lockUser(any());
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
    }

    /** 영속성 컨텍스트에서 사용자 3의 캐릭터로 찾을 엔티티를 정한다. null이면 아직 관리하지 않는 캐릭터다. */
    @SuppressWarnings("unchecked")
    private void givenManagedCharacter(Character managed) {
        when(entityManager.unwrap(SessionImplementor.class)).thenReturn(session);
        when(session.getPersistenceContextInternal()).thenReturn(persistenceContext);
        Map.Entry<Object, EntityEntry>[] entries = managed == null
            ? new Map.Entry[0]
            : new Map.Entry[] {Map.entry(managed, entityEntry)};
        when(persistenceContext.reentrantSafeEntityEntries()).thenReturn(entries);
    }

    /** 관리 중인 캐릭터의 잠금 모드와 변경 여부(findDirty 결과, null이면 변경 없음)를 정한다. */
    private void givenEntry(Character character, LockMode lockMode, int[] dirtyProperties) {
        Object[] loadedState = {character.getExp()};
        Object[] currentState = {character.getExp()};
        when(entityEntry.getLockMode()).thenReturn(lockMode);
        when(entityEntry.getLoadedState()).thenReturn(loadedState);
        when(entityEntry.getPersister()).thenReturn(persister);
        when(persister.getValues(character)).thenReturn(currentState);
        when(persister.findDirty(currentState, loadedState, character, session)).thenReturn(dirtyProperties);
    }

    private void child() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
    }

    private static Character character(int exp, GrowthStage stage) {
        Character character = Character.create(3L, "차근이");
        ReflectionTestUtils.setField(character, "id", 101L);
        character.applyGrowth(exp, stage, null);
        return character;
    }

    private void givenSavedInventory(Long inventoryId) {
        when(characterInventoryRepository.save(any(CharacterInventory.class))).thenAnswer(invocation -> {
            CharacterInventory inventory = invocation.getArgument(0);
            ReflectionTestUtils.setField(inventory, "id", inventoryId);
            return inventory;
        });
    }

    private static List<CharacterInventory> owned(Long... itemIds) {
        return Arrays.stream(itemIds).map(itemId -> CharacterInventory.create(3L, itemId)).toList();
    }

    private static CharacterItem item(Long id, EquipSlot slot) {
        CharacterItem item = CharacterItem.create("소품" + id, "설명", "/api/v1/images/character-items/" + id, 300, slot);
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    private static CharacterItem item(boolean active) {
        CharacterItem item = CharacterItem.create("노란 모자", "설명", "/api/v1/images/character-items/201", 300, EquipSlot.HEAD);
        ReflectionTestUtils.setField(item, "id", 201L);
        ReflectionTestUtils.setField(item, "active", active);
        return item;
    }
}
