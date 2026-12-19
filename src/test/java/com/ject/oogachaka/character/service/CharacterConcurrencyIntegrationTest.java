package com.ject.oogachaka.character.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.character.config.CharacterConfig;
import com.ject.oogachaka.character.config.CharacterGachaProperties;
import com.ject.oogachaka.character.dto.CharacterCreateResponse;
import com.ject.oogachaka.character.dto.CharacterGachaResponse;
import com.ject.oogachaka.character.dto.CharacterPurchaseResponse;
import com.ject.oogachaka.character.dto.CharacterNameResponse;
import com.ject.oogachaka.character.dto.EquipmentResponse;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.entity.CharacterInventory;
import com.ject.oogachaka.character.entity.CharacterItem;
import com.ject.oogachaka.character.enums.EquipSlot;
import com.ject.oogachaka.character.enums.GrowthStage;
import com.ject.oogachaka.character.repository.CharacterEquipmentRepository;
import com.ject.oogachaka.character.repository.CharacterInventoryRepository;
import com.ject.oogachaka.character.repository.CharacterItemRepository;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.idempotency.IdempotencyService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointHistoryType;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.point.repository.PointHistSpecifications;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자 행 잠금 뒤의 잠금 조회가 실제 MySQL(기본 REPEATABLE READ)에서 캐릭터 경험치·구매·가챠·장착 경합을 막는지 검증한다.
 * 생성·장착·구매는 READ COMMITTED로 실행되므로 서로 다른 사용자의 동시 요청이 gap lock 데드락 없이 끝나는지도 본다.
 * 각 스레드의 호출은 서비스 프록시를 통해 별도 트랜잭션으로 커밋된다.
 * 같은 트랜잭션 안의 검증에서 다른 트랜잭션의 커밋은 같은 스레드에서 현재 트랜잭션을 잠시 멈추고 새 트랜잭션(REQUIRES_NEW)으로 한다.
 * 멱등 응답 직렬화는 운영과 같은 Jackson 자동 설정을 쓴다.
 */
@Import({CharacterService.class, CharacterConfig.class, IdempotencyService.class})
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
class CharacterConcurrencyIntegrationTest extends MySqlIntegrationTest {

    // 스레드가 우연히 순서대로 실행된 라운드가 있어도 경쟁이 일어난 라운드를 충분히 포함하도록 반복한다.
    private static final int ROUNDS = 10;
    private static final long TIMEOUT_SECONDS = 30;
    private static final long PRICE = 300;
    private static final int CHILDREN = 4;

    @Autowired
    private CharacterService characterService;

    @Autowired
    private CharacterRepository characterRepository;

    @Autowired
    private CharacterItemRepository characterItemRepository;

    @Autowired
    private CharacterInventoryRepository characterInventoryRepository;

    @Autowired
    private CharacterEquipmentRepository characterEquipmentRepository;

    @Autowired
    private PointHistRepository pointHistRepository;

    @Autowired
    private CharacterGachaProperties characterGachaProperties;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(CHILDREN);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    // 경험치 0에서 두 요청이 동시에 50씩 올리면 둘 다 반영돼 100이 된다(덮어쓰기 없음).
    @Test
    void 동시에_경험치를_올리면_모두_반영된다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(0);
            characterService.create(childId, "차근이");

            List<Outcome<ExpIncreaseResult>> outcomes = runConcurrently(
                () -> characterService.increaseExp(childId, 50),
                () -> characterService.increaseExp(childId, 50));

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            assertThat(outcomes).extracting(outcome -> outcome.value().exp())
                .as("round %d", round).containsExactlyInAnyOrder(50, 100);
            assertThat(characterRepository.findFirstByUserIdOrderByIdAsc(childId).orElseThrow().getExp())
                .as("round %d", round).isEqualTo(100);
        }
    }

    // 같은 트랜잭션에서 경험치 0인 캐릭터를 먼저 읽어 둔 뒤 다른 트랜잭션이 50을 커밋해도,
    // 잠금 이후에는 커밋된 최신 경험치(50)에 더하므로 이 트랜잭션의 50과 합쳐 100이 된다(유실 없음).
    @Test
    void 같은_트랜잭션에서_먼저_읽은_캐릭터도_다른_트랜잭션이_올린_경험치를_잃지_않는다() {
        Long childId = saveChildWithPoint(0);
        characterService.create(childId, "차근이");

        newTransaction().executeWithoutResult(status -> {
            assertThat(characterService.getMine(childId).exp()).isZero();
            increaseExpInOtherTransaction(childId, 50);

            ExpIncreaseResult result = characterService.increaseExp(childId, 50);

            assertThat(result.exp()).isEqualTo(100);
            assertThat(result.previousStage()).isEqualTo(GrowthStage.EGG);
            assertThat(result.growthStage()).isEqualTo(GrowthStage.BABY);
        });

        Character committed = committedCharacter(childId);
        assertThat(committed.getExp()).isEqualTo(100);
        assertThat(committed.getGrowthStage()).isEqualTo(GrowthStage.BABY);
        assertThat(committed.getHatchedAt()).isNotNull();
    }

    // 같은 트랜잭션에서 잠금 조회로 올린 경험치(30)가 아직 flush되지 않은 채 다시 올리면, 다시 읽어 지우지 않고 이어서 더한다.
    @Test
    void 같은_트랜잭션에서_반영_전_경험치_변경이_있으면_유지하고_합산한다() {
        Long childId = saveChildWithPoint(0);
        characterService.create(childId, "차근이");

        newTransaction().executeWithoutResult(status -> {
            assertThat(characterService.increaseExp(childId, 30).exp()).isEqualTo(30);

            assertThat(characterService.increaseExp(childId, 20).exp()).isEqualTo(50);
        });

        assertThat(committedCharacter(childId).getExp()).isEqualTo(50);
    }

    // 잠그지 않고 읽은 캐릭터를 같은 트랜잭션에서 바꾼(flush 전) 뒤 경험치를 올려도, refresh로 그 변경을 지우지 않고 이어서 더한다.
    @Test
    void 잠그지_않고_읽어_바꾼_캐릭터도_반영_전_변경을_유지하고_합산한다() {
        Long childId = saveChildWithPoint(0);
        characterService.create(childId, "차근이");

        newTransaction().executeWithoutResult(status -> {
            Character character = characterRepository.findFirstByUserIdOrderByIdAsc(childId).orElseThrow();
            character.applyGrowth(30, GrowthStage.EGG, null);

            assertThat(characterService.increaseExp(childId, 20).exp()).isEqualTo(50);
        });

        assertThat(committedCharacter(childId).getExp()).isEqualTo(50);
    }

    // 이름 변경과 부화시키는 경험치 증가가 동시에 실행돼도 서로의 결과를 덮어쓰지 않아 이름·경험치·부화 시각이 모두 남는다.
    @Test
    void 이름_변경과_경험치_증가가_동시에_실행돼도_모두_반영된다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(0);
            characterService.create(childId, "차근이");

            List<Outcome<Object>> outcomes = runConcurrently(
                () -> characterService.rename(childId, "우가"),
                () -> characterService.increaseExp(childId, 100));

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            assertThat(((CharacterNameResponse) outcomes.get(0).value()).name()).isEqualTo("우가");
            Character committed = committedCharacter(childId);
            assertThat(committed.getName()).as("round %d", round).isEqualTo("우가");
            assertThat(committed.getExp()).as("round %d", round).isEqualTo(100);
            assertThat(committed.getGrowthStage()).as("round %d", round).isEqualTo(GrowthStage.BABY);
            assertThat(committed.getHatchedAt()).as("round %d", round).isNotNull();
        }
    }

    // 같은 멱등 키의 동시 구매는 둘 다 같은 성공 응답을 받고, 포인트 차감과 인벤토리는 한 번만 생긴다.
    @Test
    void 같은_키로_동시에_구매하면_같은_응답을_받고_한_번만_차감한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(1000);
            characterService.create(childId, "차근이");
            Long itemId = saveItem();
            String key = UUID.randomUUID().toString();

            List<Outcome<CharacterPurchaseResponse>> outcomes = runConcurrently(
                () -> characterService.purchase(childId, itemId, PRICE, key),
                () -> characterService.purchase(childId, itemId, PRICE, key));

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            CharacterPurchaseResponse first = outcomes.get(0).value();
            assertThat(outcomes.get(1).value()).as("round %d", round).isEqualTo(first);
            assertThat(first.itemId()).isEqualTo(itemId);
            assertThat(first.spentPoints()).isEqualTo(PRICE);
            assertThat(first.remainingPoints()).isEqualTo(700);
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(700);
            assertThat(histories(childId)).as("round %d", round).singleElement()
                .satisfies(history -> assertThat(history.getAmount()).isEqualTo(-PRICE));
            assertThat(characterInventoryRepository.findItemIdsByUserId(childId)).as("round %d", round)
                .containsExactly(itemId);
        }
    }

    // 다른 멱등 키로 같은 소품을 동시에 사면 하나만 성공하고 나머지는 이미 보유로 거절된다.
    @Test
    void 다른_키로_동시에_같은_소품을_구매하면_하나만_성공한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(1000);
            characterService.create(childId, "차근이");
            Long itemId = saveItem();

            List<Outcome<CharacterPurchaseResponse>> outcomes = runConcurrently(
                () -> characterService.purchase(childId, itemId, PRICE, UUID.randomUUID().toString()),
                () -> characterService.purchase(childId, itemId, PRICE, UUID.randomUUID().toString()));

            List<CharacterPurchaseResponse> successes = outcomes.stream()
                .filter(Outcome::succeeded).map(Outcome::value).toList();
            List<Throwable> failures = outcomes.stream()
                .filter(outcome -> !outcome.succeeded()).map(Outcome::error).toList();
            assertThat(successes).as("round %d", round).singleElement()
                .satisfies(response -> assertThat(response.remainingPoints()).isEqualTo(700));
            assertThat(failures).as("round %d", round).singleElement()
                .isInstanceOfSatisfying(BusinessException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ITEM_ALREADY_OWNED));
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(700);
            assertThat(histories(childId)).as("round %d", round).hasSize(1);
            assertThat(characterInventoryRepository.findItemIdsByUserId(childId)).as("round %d", round)
                .containsExactly(itemId);
        }
    }

    // 잔액이 가챠 1회 가격뿐인 자녀가 키 없이 동시에 두 번 뽑으면 하나만 성공하고 나머지는 INSUFFICIENT_POINTS다.
    // 실패한 쪽이 먼저 저장한 인벤토리는 롤백되어 보유 소품·포인트 이력이 하나씩만 남는다(이중 차감 없음).
    // 빈 DB에서 단독 실행해도 두 번째 뽑기가 NO_DRAWABLE_CHARACTER_ITEM이 아니라 잔액 부족에 걸리도록 판매 중 소품을 둘 이상 둔다.
    @Test
    void 잔액이_한_번뿐이면_동시에_뽑아도_한_번만_지급하고_차감한다() throws Exception {
        long price = characterGachaProperties.getPrice();
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(price);
            characterService.create(childId, "차근이");
            saveItem();
            saveItem();

            List<Outcome<CharacterGachaResponse>> outcomes = runConcurrently(
                () -> characterService.draw(childId, null),
                () -> characterService.draw(childId, null));

            List<CharacterGachaResponse> successes = outcomes.stream()
                .filter(Outcome::succeeded).map(Outcome::value).toList();
            List<Throwable> failures = outcomes.stream()
                .filter(outcome -> !outcome.succeeded()).map(Outcome::error).toList();
            assertThat(successes).as("round %d", round).singleElement()
                .satisfies(response -> assertThat(response.remainingPoints()).isZero());
            assertThat(failures).as("round %d", round).singleElement()
                .isInstanceOfSatisfying(BusinessException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_POINTS));
            assertThat(committedPoint(childId)).as("round %d", round).isZero();
            assertThat(histories(childId)).as("round %d", round).singleElement()
                .satisfies(history -> assertThat(history.getReason()).isEqualTo(PointReason.CHARACTER_GACHA));
            assertThat(characterInventoryRepository.findItemIdsByUserId(childId)).as("round %d", round)
                .containsExactly(successes.get(0).itemId());
        }
    }

    // 뽑을 소품이 하나뿐이고 잔액이 두 번 분량이어도, 동시에 두 번 뽑으면 하나만 그 소품을 받고 나머지는 NO_DRAWABLE_CHARACTER_ITEM이다.
    // 사용자 행 잠금 뒤 보유 목록을 다시 읽으므로 같은 소품이 중복 지급되거나 두 번 차감되지 않는다.
    @Test
    void 남은_소품이_하나면_동시에_뽑아도_중복_지급하지_않는다() throws Exception {
        long price = characterGachaProperties.getPrice();
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(price * 2);
            characterService.create(childId, "차근이");
            Long itemId = saveItem();
            ownAllActiveItemsExcept(childId, itemId);

            List<Outcome<CharacterGachaResponse>> outcomes = runConcurrently(
                () -> characterService.draw(childId, null),
                () -> characterService.draw(childId, null));

            List<CharacterGachaResponse> successes = outcomes.stream()
                .filter(Outcome::succeeded).map(Outcome::value).toList();
            List<Throwable> failures = outcomes.stream()
                .filter(outcome -> !outcome.succeeded()).map(Outcome::error).toList();
            assertThat(successes).as("round %d", round).singleElement()
                .satisfies(response -> assertThat(response.itemId()).isEqualTo(itemId));
            assertThat(failures).as("round %d", round).singleElement()
                .isInstanceOfSatisfying(BusinessException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NO_DRAWABLE_CHARACTER_ITEM));
            assertThat(characterInventoryRepository.findItemIdsByUserId(childId)).as("round %d", round)
                .containsOnlyOnce(itemId);
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(price);
            assertThat(histories(childId)).as("round %d", round).hasSize(1);
        }
    }

    // 같은 멱등 키로 동시에 뽑으면 둘 다 같은 응답을 받고 지급과 차감은 한 번만 일어난다.
    @Test
    void 같은_키로_동시에_뽑으면_같은_응답을_받고_한_번만_차감한다() throws Exception {
        long price = characterGachaProperties.getPrice();
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(price * 2);
            characterService.create(childId, "차근이");
            saveItem();
            String key = UUID.randomUUID().toString();

            List<Outcome<CharacterGachaResponse>> outcomes = runConcurrently(
                () -> characterService.draw(childId, key),
                () -> characterService.draw(childId, key));

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            assertThat(outcomes.get(1).value()).as("round %d", round).isEqualTo(outcomes.get(0).value());
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(price);
            assertThat(histories(childId)).as("round %d", round).hasSize(1);
            assertThat(characterInventoryRepository.findItemIdsByUserId(childId)).as("round %d", round)
                .containsExactly(outcomes.get(0).value().itemId());
        }
    }

    // 판매 중인 소품을 모두 뽑을 때까지 뽑으면 각 소품을 정확히 한 번씩 받고 판매 중지 소품은 받지 않는다.
    // 그 뒤의 뽑기는 409 NO_DRAWABLE_CHARACTER_ITEM이며 잔액과 이력이 바뀌지 않는다.
    // 빈 DB에서 단독 실행해도 의미가 있도록 판매 중 소품 3개와 판매 중지 소품 1개를 직접 만든다.
    // 공유 DB에 다른 테스트가 남긴 판매 중 소품이 있으면 그것까지 뽑을 대상에 포함한다.
    @Test
    void 판매_중인_소품을_모두_뽑으면_더_뽑지_못하고_차감하지_않는다() {
        long price = characterGachaProperties.getPrice();
        List<Long> seededActiveIds = List.of(saveItem(), saveItem(), saveItem());
        Long inactiveId = saveItem(false);
        List<Long> activeIds = newTransaction().execute(status -> characterItemRepository.findByActiveTrueOrderByIdAsc().stream()
            .map(CharacterItem::getId).toList());
        assertThat(activeIds).containsAll(seededActiveIds).doesNotContain(inactiveId);
        Long childId = saveChildWithPoint(price * activeIds.size() + price);
        characterService.create(childId, "차근이");

        for (int i = 0; i < activeIds.size(); i++) {
            characterService.draw(childId, null);
        }
        assertThatThrownBy(() -> characterService.draw(childId, null))
            .isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NO_DRAWABLE_CHARACTER_ITEM));

        assertThat(characterInventoryRepository.findItemIdsByUserId(childId))
            .doesNotHaveDuplicates()
            .containsExactlyInAnyOrderElementsOf(activeIds)
            .containsAll(seededActiveIds)
            .doesNotContain(inactiveId);
        assertThat(committedPoint(childId)).isEqualTo(price);
        assertThat(histories(childId)).hasSize(activeIds.size());
    }

    // 서로 다른 자녀들이 각자 다른 소품을 동시에 사도 데드락·오류 없이 모두 성공하고 각자 한 번씩만 차감된다.
    @Test
    void 서로_다른_자녀가_동시에_다른_소품을_구매하면_모두_성공한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            List<Long> children = saveChildrenWithCharacter();
            List<Long> items = new ArrayList<>();
            for (int i = 0; i < CHILDREN; i++) {
                items.add(saveItem());
            }

            List<Callable<CharacterPurchaseResponse>> tasks = new ArrayList<>();
            for (int i = 0; i < CHILDREN; i++) {
                Long childId = children.get(i);
                Long itemId = items.get(i);
                tasks.add(() -> characterService.purchase(childId, itemId, PRICE, UUID.randomUUID().toString()));
            }
            List<Outcome<CharacterPurchaseResponse>> outcomes = runConcurrently(tasks);

            assertAllPurchased(round, outcomes, children, items);
        }
    }

    // 서로 다른 자녀들이 같은 소품을 동시에 사도 소유는 사용자별이라 모두 성공한다.
    @Test
    void 서로_다른_자녀가_동시에_같은_소품을_구매하면_모두_성공한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            List<Long> children = saveChildrenWithCharacter();
            Long itemId = saveItem();

            List<Callable<CharacterPurchaseResponse>> tasks = new ArrayList<>();
            for (Long childId : children) {
                tasks.add(() -> characterService.purchase(childId, itemId, PRICE, UUID.randomUUID().toString()));
            }
            List<Outcome<CharacterPurchaseResponse>> outcomes = runConcurrently(tasks);

            assertAllPurchased(round, outcomes, children, Collections.nCopies(CHILDREN, itemId));
        }
    }

    // 빈 슬롯에 같은 소품을 동시에 장착하면 둘 다 성공하고 장착 행은 하나만 남는다.
    @Test
    void 빈_슬롯에_같은_소품을_동시에_장착하면_모두_성공한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(0);
            Long characterId = characterService.create(childId, "차근이").characterId();
            Long itemId = saveItem();
            Long inventoryId = newTransaction().execute(status ->
                characterInventoryRepository.save(CharacterInventory.create(childId, itemId)).getId());

            List<Outcome<EquipmentResponse>> outcomes = runConcurrently(
                () -> characterService.equip(childId, "HEAD", inventoryId),
                () -> characterService.equip(childId, "HEAD", inventoryId));

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> {
                assertThat(outcome.error()).isNull();
                assertThat(outcome.value().inventoryId()).isEqualTo(inventoryId);
            });
            assertThat(characterEquipmentRepository.findByCharacterId(characterId)).as("round %d", round)
                .singleElement()
                .satisfies(equipment -> {
                    assertThat(equipment.getEquipSlot()).isEqualTo(EquipSlot.HEAD);
                    assertThat(equipment.getCharacterInventoryId()).isEqualTo(inventoryId);
                });
        }
    }

    /** i번째 요청이 i번째 자녀의 i번째 소품 구매로 성공했는지, 잔액·포인트 이력·인벤토리가 자녀별로 한 번씩인지 본다. */
    private void assertAllPurchased(int round, List<Outcome<CharacterPurchaseResponse>> outcomes,
                                    List<Long> children, List<Long> items) {
        assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        for (int i = 0; i < CHILDREN; i++) {
            Long childId = children.get(i);
            Long itemId = items.get(i);
            CharacterPurchaseResponse response = outcomes.get(i).value();
            assertThat(response.itemId()).as("round %d child %d", round, i).isEqualTo(itemId);
            assertThat(response.remainingPoints()).as("round %d child %d", round, i).isEqualTo(700);
            assertThat(committedPoint(childId)).as("round %d child %d", round, i).isEqualTo(700);
            assertThat(histories(childId)).as("round %d child %d", round, i).singleElement()
                .satisfies(history -> assertThat(history.getAmount()).isEqualTo(-PRICE));
            assertThat(characterInventoryRepository.findItemIdsByUserId(childId)).as("round %d child %d", round, i)
                .containsExactly(itemId);
        }
    }

    /** 잔액 1000과 캐릭터를 가진 자녀를 CHILDREN명 만든다. */
    private List<Long> saveChildrenWithCharacter() {
        List<Long> children = new ArrayList<>();
        for (int i = 0; i < CHILDREN; i++) {
            Long childId = saveChildWithPoint(1000);
            characterService.create(childId, "차근이");
            children.add(childId);
        }
        return children;
    }

    // 서로 다른 자녀들이 동시에 캐릭터를 만들어도 데드락·오류 없이 모두 성공하고 자녀마다 한 마리만 생긴다.
    @Test
    void 서로_다른_자녀가_동시에_캐릭터를_만들면_모두_성공한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            List<Long> children = new ArrayList<>();
            List<Callable<CharacterCreateResponse>> tasks = new ArrayList<>();
            for (int i = 0; i < CHILDREN; i++) {
                Long childId = saveChildWithPoint(0);
                children.add(childId);
                tasks.add(() -> characterService.create(childId, "차근이"));
            }

            List<Outcome<CharacterCreateResponse>> outcomes = runConcurrently(tasks);

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            for (int i = 0; i < CHILDREN; i++) {
                Long childId = children.get(i);
                Long characterId = outcomes.get(i).value().characterId();
                var characters = newTransaction().execute(status -> characterRepository.findByUserIdForUpdate(childId));
                assertThat(characters)
                    .as("round %d child %d", round, i)
                    .singleElement()
                    .satisfies(character -> assertThat(character.getId()).isEqualTo(characterId));
            }
        }
    }

    // 서로 다른 자녀들이 동시에 빈 슬롯에 장착해도 데드락·오류 없이 모두 성공하고 자녀마다 장착 행이 하나다.
    @Test
    void 서로_다른_자녀가_동시에_빈_슬롯에_장착하면_모두_성공한다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            List<Long> characterIds = new ArrayList<>();
            List<Long> inventoryIds = new ArrayList<>();
            List<Callable<EquipmentResponse>> tasks = new ArrayList<>();
            for (int i = 0; i < CHILDREN; i++) {
                Long childId = saveChildWithPoint(0);
                characterIds.add(characterService.create(childId, "차근이").characterId());
                Long itemId = saveItem();
                Long inventoryId = newTransaction().execute(status ->
                    characterInventoryRepository.save(CharacterInventory.create(childId, itemId)).getId());
                inventoryIds.add(inventoryId);
                tasks.add(() -> characterService.equip(childId, "HEAD", inventoryId));
            }

            List<Outcome<EquipmentResponse>> outcomes = runConcurrently(tasks);

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            for (int i = 0; i < CHILDREN; i++) {
                Long inventoryId = inventoryIds.get(i);
                assertThat(outcomes.get(i).value().inventoryId()).as("round %d child %d", round, i).isEqualTo(inventoryId);
                assertThat(characterEquipmentRepository.findByCharacterId(characterIds.get(i)))
                    .as("round %d child %d", round, i)
                    .singleElement()
                    .satisfies(equipment -> assertThat(equipment.getCharacterInventoryId()).isEqualTo(inventoryId));
            }
        }
    }

    /** 현재 트랜잭션을 멈추고 새 트랜잭션에서 경험치를 올려 커밋한다. 새 트랜잭션은 새 영속성 컨텍스트를 쓴다. */
    private void increaseExpInOtherTransaction(Long userId, int amount) {
        TransactionTemplate other = newTransaction();
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        other.executeWithoutResult(status -> characterService.increaseExp(userId, amount));
    }

    /** 커밋된 캐릭터를 새 영속성 컨텍스트에서 읽는다. */
    private Character committedCharacter(Long userId) {
        return characterRepository.findFirstByUserIdOrderByIdAsc(userId).orElseThrow();
    }

    private Long saveItem() {
        return saveItem(true);
    }

    /** 공유 DB에 쌓인 다른 판매 중 소품을 모두 보유시켜, 이 자녀가 뽑을 수 있는 소품을 excludedItemId 하나로 만든다. */
    private void ownAllActiveItemsExcept(Long userId, Long excludedItemId) {
        newTransaction().executeWithoutResult(status -> characterItemRepository.findByActiveTrueOrderByIdAsc().stream()
            .map(CharacterItem::getId)
            .filter(id -> !id.equals(excludedItemId))
            .forEach(id -> characterInventoryRepository.save(CharacterInventory.create(userId, id))));
    }

    private Long saveItem(boolean active) {
        return newTransaction().execute(status -> {
            CharacterItem item = CharacterItem.create("노란 모자", "설명", null, PRICE, EquipSlot.HEAD);
            ReflectionTestUtils.setField(item, "active", active);
            return characterItemRepository.save(item).getId();
        });
    }

    private <T> List<Outcome<T>> runConcurrently(Callable<T> first, Callable<T> second) throws InterruptedException {
        return runConcurrently(List.of(first, second));
    }

    /** 작업들을 래치로 동시에 출발시키고, 요청 순서대로 각 결과(성공 값 또는 예외)를 모은다. */
    private <T> List<Outcome<T>> runConcurrently(List<Callable<T>> tasks) throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (Callable<T> task : tasks) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new TimeoutException("출발 신호를 받지 못했습니다.");
                }
                return task.call();
            }));
        }
        if (!ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("작업 스레드가 준비되지 않았습니다.");
        }
        start.countDown();
        List<Outcome<T>> outcomes = new ArrayList<>();
        for (Future<T> future : futures) {
            try {
                outcomes.add(new Outcome<>(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), null));
            } catch (ExecutionException exception) {
                outcomes.add(new Outcome<>(null, exception.getCause()));
            } catch (TimeoutException exception) {
                throw new AssertionError("동시 요청이 제한 시간 안에 끝나지 않았습니다.", exception);
            }
        }
        return outcomes;
    }

    private List<PointHist> histories(Long userId) {
        return pointHistRepository.findAll(PointHistSpecifications.history(userId, PointHistoryType.ALL, null, null));
    }

    private record Outcome<T>(T value, Throwable error) {

        boolean succeeded() {
            return error == null;
        }
    }
}
