package com.ject.oogachaka.character.service;

import com.ject.oogachaka.character.config.CharacterExpProperties;
import com.ject.oogachaka.character.config.CharacterGachaProperties;
import com.ject.oogachaka.character.dto.CharacterCreateResponse;
import com.ject.oogachaka.character.dto.CharacterDetailResponse;
import com.ject.oogachaka.character.dto.CharacterGachaResponse;
import com.ject.oogachaka.character.dto.CharacterItemResponse;
import com.ject.oogachaka.character.dto.CharacterNameResponse;
import com.ject.oogachaka.character.dto.CharacterPurchaseResponse;
import com.ject.oogachaka.character.dto.EquipmentResponse;
import com.ject.oogachaka.character.dto.GrowthResponse;
import com.ject.oogachaka.character.dto.InventoryItemResponse;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.entity.CharacterEquipment;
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
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.global.utils.PageRequests;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.service.PointLedgerEntry;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.user.service.UserService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.LockMode;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 캐릭터 생성·조회·이름·인벤토리·장착과 소품 1회 구매·가챠 뽑기, 경험치 가산.
 * 미션 보상받기 화면은 구현하지 않는다. 지급 쪽은 grantMissionExp 또는 increaseExp를 호출한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CharacterService {

    static final String PURCHASE_SCOPE = "CHARACTER_ITEM_PURCHASE";
    static final String GACHA_SCOPE = "CHARACTER_ITEM_GACHA";
    /** 가챠 요청에는 본문이 없으므로 멱등 지문은 상수다. 서버 가격 설정에 묶지 않아 가격이 바뀌어도 재요청이 충돌하지 않는다. */
    static final String GACHA_FINGERPRINT = "gacha";
    private static final Sort NEWEST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final CharacterRepository characterRepository;
    private final CharacterInventoryRepository characterInventoryRepository;
    private final CharacterEquipmentRepository characterEquipmentRepository;
    private final CharacterItemRepository characterItemRepository;
    private final PointService pointService;
    private final UserService userService;
    private final FamilyService familyService;
    private final IdempotencyService idempotencyService;
    private final CharacterExpProperties characterExpProperties;
    private final CharacterGachaProperties characterGachaProperties;
    private final RandomGenerator characterExpRandom;
    private final EntityManager entityManager;
    private final ChildCharacterInitializer childCharacterInitializer;

    /**
     * 자녀의 첫 캐릭터를 만든다. 사용자 행 잠금으로 같은 사용자의 생성 요청을 직렬화하고, 잠금 조회로 먼저 커밋된 캐릭터를 확인한다.
     * READ COMMITTED로 실행한다. 잠금 조회는 {@code idx_characters_user_id}로 해당 사용자 범위만 잠그고,
     * 간격 잠금은 잡지 않으므로 서로 다른 사용자의 동시 생성이 데드락에 빠지지 않는다.
     * 이미 열린 트랜잭션 안에서 부르면 격리 수준 지정은 무시되고 바깥 격리 수준을 따른다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CharacterCreateResponse create(Long userId, String name) {
        requireChild(userId);
        String normalized = normalizeName(name);
        userService.lockUser(userId);
        if (!characterRepository.findByUserIdForUpdate(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.CHARACTER_ALREADY_EXISTS);
        }
        Character character = characterRepository.save(Character.create(userId, normalized));
        return CharacterCreateResponse.from(character);
    }

    public CharacterDetailResponse getMine(Long userId) {
        requireChild(userId);
        Character character = getCharacter(userId);
        return new CharacterDetailResponse(
            character.getId(),
            character.getName(),
            character.getGrowthStage().name(),
            character.getExp(),
            utc(character.getHatchedAt()),
            utc(character.getCreatedAt()),
            growthOf(character),
            listEquipment(character)
        );
    }

    /**
     * 이름을 바꾼다. 사용자 행을 잠근 뒤 캐릭터를 잠금 조회로 읽는다.
     * 이름만 바꿔도 기본 UPDATE는 경험치·단계·부화 시각을 함께 쓰므로, 먼저 일반 조회하면 그 사이 커밋된 성장을 덮어쓴다.
     * READ COMMITTED로 실행한다. 잠금 조회는 {@code idx_characters_user_id}로 해당 사용자 범위만 잠그고
     * 간격 잠금은 잡지 않아, 다른 사용자의 생성·장착과 데드락이 나지 않는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CharacterNameResponse rename(Long userId, String name) {
        requireChild(userId);
        String normalized = normalizeName(name);
        userService.lockUser(userId);
        Character character = getCharacterForUpdate(userId);
        character.rename(normalized);
        // updatedAt은 flush 때 채워진다. 응답이 이전 시각을 반환하지 않도록 먼저 쓴다.
        characterRepository.saveAndFlush(character);
        return CharacterNameResponse.from(character);
    }

    public PageResponse<InventoryItemResponse> listInventory(Long userId, Integer page, Integer size, String equipSlot) {
        requireChild(userId);
        Character character = getCharacter(userId);
        EquipSlot slot = parseSlot(equipSlot, ErrorCode.INVALID_QUERY_PARAMETER, true);
        Pageable pageable = PageRequests.of(page, size, NEWEST);
        Page<CharacterInventory> inventories = slot == null
            ? characterInventoryRepository.findByUserId(userId, pageable)
            : characterInventoryRepository.findByUserIdAndEquipSlot(userId, slot, pageable);
        Map<Long, CharacterItem> items = itemsById(inventories.getContent());
        Set<Long> equippedIds = equippedInventoryIds(character.getId());
        List<InventoryItemResponse> body = inventories.getContent().stream()
            .map(inventory -> {
                CharacterItem item = items.get(inventory.getCharacterItemId());
                if (item == null) {
                    throw new BusinessException(ErrorCode.CHARACTER_OR_INVENTORY_NOT_FOUND);
                }
                return InventoryItemResponse.of(inventory, item, equippedIds.contains(inventory.getId()));
            })
            .toList();
        return PageResponse.of(body, inventories);
    }

    /**
     * 보유한 소품을 슬롯에 장착한다. 사용자 행 잠금으로 같은 사용자의 장착 요청을 직렬화하고, 슬롯을 잠금 조회로 읽어
     * 빈 슬롯에 같은 소품을 동시에 장착해도 둘 다 성공하고 장착 행은 하나만 남는다.
     * READ COMMITTED로 실행한다. 빈 슬롯의 잠금 조회가 간격 잠금(gap lock)을 잡지 않으므로, 서로 다른 사용자의 동시 장착이
     * 데드락에 빠지지 않는다. 이미 열린 트랜잭션 안에서 부르면 격리 수준 지정은 무시되고 바깥 격리 수준을 따른다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public EquipmentResponse equip(Long userId, String equipSlot, Long inventoryId) {
        requireChild(userId);
        userService.lockUser(userId);
        EquipSlot slot = parseSlot(equipSlot, ErrorCode.INVALID_EQUIPMENT_REQUEST, false);
        if (inventoryId == null || inventoryId <= 0) {
            throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
        }
        Character character = getCharacter(userId, ErrorCode.CHARACTER_OR_INVENTORY_NOT_FOUND);
        CharacterInventory inventory = characterInventoryRepository.findById(inventoryId)
            .orElseThrow(() -> new BusinessException(ErrorCode.CHARACTER_OR_INVENTORY_NOT_FOUND));
        if (!inventory.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        CharacterItem item = characterItemRepository.findById(inventory.getCharacterItemId())
            .orElseThrow(() -> new BusinessException(ErrorCode.CHARACTER_OR_INVENTORY_NOT_FOUND));
        if (item.getEquipSlot() != slot) {
            throw new BusinessException(ErrorCode.EQUIP_SLOT_MISMATCH);
        }
        CharacterEquipment equipment = characterEquipmentRepository.findByCharacterIdAndEquipSlot(character.getId(), slot)
            .orElse(null);
        if (equipment == null) {
            equipment = characterEquipmentRepository.save(CharacterEquipment.create(character.getId(), inventory.getId(), slot));
        } else if (!equipment.getCharacterInventoryId().equals(inventory.getId())) {
            equipment.replaceInventory(inventory.getId());
        }
        return new EquipmentResponse(slot.name(), inventory.getId(), item.getId(), item.getName(), item.getImageUrl());
    }

    @Transactional
    public void unequip(Long userId, String equipSlot) {
        requireChild(userId);
        userService.lockUser(userId);
        EquipSlot slot = parseSlot(equipSlot, ErrorCode.INVALID_EQUIPMENT_REQUEST, false);
        Character character = getCharacter(userId, ErrorCode.CHARACTER_OR_INVENTORY_NOT_FOUND);
        characterEquipmentRepository.deleteByCharacterIdAndEquipSlot(character.getId(), slot);
    }

    public PageResponse<CharacterItemResponse> listItems(Long userId, Integer page, Integer size, String equipSlot) {
        requireChild(userId);
        getCharacter(userId);
        EquipSlot slot = parseSlot(equipSlot, ErrorCode.INVALID_QUERY_PARAMETER, true);
        Pageable pageable = PageRequests.of(page, size, NEWEST);
        Page<CharacterItem> items = slot == null
            ? characterItemRepository.findByActiveTrue(pageable)
            : characterItemRepository.findByActiveTrueAndEquipSlot(slot, pageable);
        Set<Long> owned = Set.copyOf(characterInventoryRepository.findItemIdsByUserId(userId));
        return PageResponse.of(items.getContent().stream()
            .map(item -> CharacterItemResponse.of(item, owned.contains(item.getId())))
            .toList(), items);
    }

    /**
     * 소품을 한 번 구매한다. 같은 멱등 키의 재요청은 저장된 최초 응답을 돌려준다.
     * READ COMMITTED로 실행한다. 사용자 행 잠금으로 같은 사용자의 요청을 직렬화하면 일반 조회도 앞선 커밋을 보므로
     * 멱등 기록을 잠금 읽기 없이 확인하고, gap lock이 없어 서로 다른 사용자의 동시 구매가 데드락에 빠지지 않는다.
     * 컨트롤러는 바깥 트랜잭션 없이 호출한다. 이미 열린 트랜잭션 안에서 부르면 격리 수준 지정은 무시되고 바깥 격리 수준을 따른다.
     * 바깥이 REPEATABLE READ이면 같은 키 동시 재요청이 저장된 응답 대신 ITEM_ALREADY_OWNED나 IDEMPOTENCY_KEY_CONFLICT를 받을 수 있고
     * 다른 사용자와의 데드락 위험도 돌아온다. 중복 소유와 이중 차감은 인벤토리 잠금 조회가 여전히 막는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CharacterPurchaseResponse purchase(Long userId, Long itemId, Long expectedPrice, String idempotencyKey) {
        requireChild(userId);
        if (itemId == null || itemId <= 0 || expectedPrice == null || expectedPrice <= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String key = normalizeIdempotencyKey(idempotencyKey);
        // 멱등 기록 조회 전에 잠근다. 같은 키의 동시 요청이 앞선 커밋을 기다렸다가 저장된 응답을 받는다.
        userService.lockUser(userId);
        return idempotencyService.execute(userId, PURCHASE_SCOPE, key, itemId + ":" + expectedPrice,
            CharacterPurchaseResponse.class,
            () -> purchaseOnce(userId, itemId, expectedPrice));
    }

    /**
     * 판매 중이고 아직 보유하지 않은 소품 하나를 균등하게 뽑아 지급하고 가챠 가격만큼 포인트를 차감한다.
     * 멱등 키가 없으면 매 요청이 새 뽑기다. 키가 있으면 UUID여야 하고, 같은 키의 재요청은 저장된 최초 응답을 돌려준다.
     * 요청 본문이 없으므로 멱등 지문은 상수({@value #GACHA_FINGERPRINT})다. 서버 가챠 가격 설정이 배포 중이나 뒤에 바뀌어도
     * 같은 키의 재요청은 충돌 없이 최초 응답(당시 차감 금액 포함)을 그대로 받는다.
     * READ COMMITTED로 실행한다. 사용자 행 잠금으로 같은 사용자의 뽑기·구매를 직렬화하고, 보유 소품은 잠금 조회로 읽어
     * 앞서 커밋된 지급을 보고 같은 소품의 중복 지급과 이중 차감을 막는다. gap lock이 없어 다른 사용자와 데드락도 없다.
     * 이미 열린 트랜잭션 안에서 부르면 격리 수준 지정은 무시되고 바깥 격리 수준을 따른다. 보유 소품 잠금 조회는 바깥이
     * REPEATABLE READ여도 현재 읽기라 중복 지급을 막지만, 다른 사용자와의 데드락 위험은 돌아온다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CharacterGachaResponse draw(Long userId, String idempotencyKey) {
        requireChild(userId);
        String key = idempotencyKey == null ? null : normalizeIdempotencyKey(idempotencyKey);
        // 멱등 기록 조회 전에 잠근다. 같은 키의 동시 요청이 앞선 커밋을 기다렸다가 저장된 응답을 받는다.
        userService.lockUser(userId);
        long price = characterGachaProperties.getPrice();
        if (key == null) {
            return drawOnce(userId, price);
        }
        return idempotencyService.execute(userId, GACHA_SCOPE, key, GACHA_FINGERPRINT,
            CharacterGachaResponse.class, () -> drawOnce(userId, price));
    }

    /**
     * 보상받기에서 호출한다. 금액은 설정 범위(기본 8~12, 양끝 포함)에서 균등하게 뽑은 정수다.
     * 단계가 바뀌면 evolved가 true이고, 알을 벗어나면 hatchedAt을 한 번 기록한다.
     * 같은 트랜잭션에서 먼저 읽은 깨끗한 캐릭터는 잠근 뒤 최신 커밋 값으로 다시 읽는다. 잠금 전 미반영 변경은 지우지 않는다.
     * 이 메서드가 트랜잭션을 연다. 바로 아래 메서드를 자기 호출하므로 격리 수준은 여기에 둔다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ExpIncreaseResult grantMissionExp(Long userId) {
        childCharacterInitializer.initialize(userId);
        return increaseExp(userId, characterExpProperties.rollMissionExp(characterExpRandom));
    }

    /**
     * 지정한 양만큼 누적 경험치를 올리고, 설정의 임계값에 따라 단계를 맞춘다. amount는 1 이상이다.
     * 사용자 행을 잠근 뒤 {@code getCharacterForUpdate}로 커밋된 최신 경험치를 읽는다.
     * READ COMMITTED로 실행한다. 잠금 조회는 {@code idx_characters_user_id}로 해당 사용자 범위만 잠그고
     * 간격 잠금은 잡지 않으므로, 다른 사용자의 캐릭터 변경과 데드락이 나지 않는다.
     * 이미 열린 트랜잭션 안에서 부르면 격리 수준 지정은 무시되고 바깥 격리 수준을 따른다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ExpIncreaseResult increaseExp(Long userId, int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("경험치는 1 이상이어야 합니다.");
        }
        userService.lockUser(userId);
        Character character = getCharacterForUpdate(userId);
        GrowthStage previous = character.getGrowthStage();
        int updated;
        try {
            updated = Math.addExact(character.getExp(), amount);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("경험치가 저장 범위를 초과했습니다.");
        }
        GrowthStage stage = characterExpProperties.stageOf(updated);
        LocalDateTime hatchedAt = character.getHatchedAt();
        if (previous == GrowthStage.EGG && stage != GrowthStage.EGG && hatchedAt == null) {
            hatchedAt = LocalDateTime.now(ZoneOffset.UTC);
        }
        character.applyGrowth(updated, stage, hatchedAt);
        return new ExpIncreaseResult(character.getId(), previous, stage, updated, previous != stage, hatchedAt);
    }

    /** purchase가 사용자 행을 잠근 뒤 호출한다. */
    private CharacterPurchaseResponse purchaseOnce(Long userId, Long itemId, Long expectedPrice) {
        getCharacter(userId, ErrorCode.CHARACTER_OR_ITEM_NOT_FOUND);
        CharacterItem item = characterItemRepository.findById(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.CHARACTER_OR_ITEM_NOT_FOUND));
        if (!item.isActive()) {
            throw new BusinessException(ErrorCode.ITEM_NOT_FOR_SALE);
        }
        if (item.getPrice() != expectedPrice) {
            throw new BusinessException(ErrorCode.PRICE_CHANGED);
        }
        if (!characterInventoryRepository.findByUserIdAndCharacterItemIdForUpdate(userId, itemId).isEmpty()) {
            throw new BusinessException(ErrorCode.ITEM_ALREADY_OWNED);
        }
        CharacterInventory inventory = characterInventoryRepository.save(CharacterInventory.create(userId, item.getId()));
        PointLedgerEntry ledger = pointService.spend(
            userId, item.getPrice(), PointReason.CHARACTER_PURCHASE, PointReferenceType.CHARACTER, inventory.getId());
        return new CharacterPurchaseResponse(
            inventory.getId(), item.getId(), item.getPrice(), ledger.balance(), OffsetDateTime.now(ZoneOffset.UTC));
    }

    /**
     * draw가 사용자 행을 잠근 뒤 호출한다. 뽑을 소품이 없으면 포인트를 차감하기 전에 거절한다.
     * 보유 소품은 잠금 조회로 읽어 바깥 트랜잭션의 스냅샷과 관계없이 InnoDB가 현재 읽기를 하게 한다.
     * 잔액이 부족하면 spend가 예외를 던지고 트랜잭션이 인벤토리 저장까지 되돌린다.
     */
    private CharacterGachaResponse drawOnce(Long userId, long price) {
        getCharacter(userId, ErrorCode.CHARACTER_NOT_FOUND);
        Set<Long> owned = characterInventoryRepository.findByUserIdForUpdate(userId).stream()
            .map(CharacterInventory::getCharacterItemId)
            .collect(Collectors.toUnmodifiableSet());
        List<CharacterItem> candidates = characterItemRepository.findByActiveTrueOrderByIdAsc().stream()
            .filter(item -> !owned.contains(item.getId()))
            .toList();
        if (candidates.isEmpty()) {
            throw new BusinessException(ErrorCode.NO_DRAWABLE_CHARACTER_ITEM);
        }
        CharacterItem item = candidates.get(characterExpRandom.nextInt(candidates.size()));
        CharacterInventory inventory = characterInventoryRepository.save(CharacterInventory.create(userId, item.getId()));
        PointLedgerEntry ledger = pointService.spend(
            userId, price, PointReason.CHARACTER_GACHA, PointReferenceType.CHARACTER, inventory.getId());
        return new CharacterGachaResponse(
            inventory.getId(), item.getId(), item.getName(), item.getDescription(), item.getImageUrl(), item.getEquipSlot(),
            price, ledger.balance(), OffsetDateTime.now(ZoneOffset.UTC));
    }

    private List<EquipmentResponse> listEquipment(Character character) {
        List<CharacterEquipment> equipped = characterEquipmentRepository.findByCharacterId(character.getId());
        if (equipped.isEmpty()) {
            return List.of();
        }
        Map<Long, CharacterInventory> inventories = characterInventoryRepository.findAllById(
                equipped.stream().map(CharacterEquipment::getCharacterInventoryId).toList()).stream()
            .collect(Collectors.toMap(CharacterInventory::getId, Function.identity()));
        Map<Long, CharacterItem> items = characterItemRepository.findAllById(
                inventories.values().stream().map(CharacterInventory::getCharacterItemId).toList()).stream()
            .collect(Collectors.toMap(CharacterItem::getId, Function.identity()));
        return equipped.stream().map(equipment -> {
            CharacterInventory inventory = inventories.get(equipment.getCharacterInventoryId());
            CharacterItem item = inventory == null ? null : items.get(inventory.getCharacterItemId());
            return new EquipmentResponse(
                equipment.getEquipSlot().name(),
                equipment.getCharacterInventoryId(),
                item == null ? null : item.getId(),
                item == null ? null : item.getName(),
                item == null ? null : item.getImageUrl());
        }).toList();
    }

    private Map<Long, CharacterItem> itemsById(List<CharacterInventory> inventories) {
        return characterItemRepository.findAllById(
                inventories.stream().map(CharacterInventory::getCharacterItemId).distinct().toList()).stream()
            .collect(Collectors.toMap(CharacterItem::getId, Function.identity()));
    }

    private Set<Long> equippedInventoryIds(Long characterId) {
        return characterEquipmentRepository.findByCharacterId(characterId).stream()
            .map(CharacterEquipment::getCharacterInventoryId)
            .collect(Collectors.toSet());
    }

    private GrowthResponse growthOf(Character character) {
        GrowthStage stage = character.getGrowthStage();
        Integer next = characterExpProperties.nextStageExp(stage);
        return new GrowthResponse(
            characterExpProperties.stageStart(stage),
            next == null ? null : next.longValue(),
            characterExpProperties.progressPercent(character.getExp(), stage),
            next == null
        );
    }

    private Character getCharacter(Long userId) {
        return getCharacter(userId, ErrorCode.CHARACTER_NOT_FOUND);
    }

    private Character getCharacter(Long userId, ErrorCode missing) {
        return characterRepository.findFirstByUserIdOrderByIdAsc(userId)
            .orElseThrow(() -> new BusinessException(missing));
    }

    /**
     * 사용자 행을 잠근 뒤 호출한다. 캐릭터 행을 잠그고, 커밋된 최신 값을 담은 캐릭터를 돌려준다.
     * 일반 조회는 잠금 전 스냅샷을 읽고, 잠금 조회도 이미 관리 중인 엔티티의 필드는 다시 채우지 않으므로
     * 같은 트랜잭션에서 먼저 읽어 둔 캐릭터는 영속성 컨텍스트의 상태에 따라 다르게 다룬다.
     * <ul>
     *   <li>영속성 컨텍스트에 없으면 잠금 조회 한 번으로 읽는다.</li>
     *   <li>이미 행 잠금을 가졌다면({@link #holdsRowLock}) 그 뒤 변경은 모두 이 영속성 컨텍스트에 있으므로 그대로 쓴다.
     *       다시 refresh하면 Hibernate가 잠금 절 없이 일반 조회해 스냅샷 값으로 되돌린다.</li>
     *   <li>잠그지 않고 읽어 둔 깨끗한 캐릭터는 flush 없이 잠금과 함께 다시 읽어 최신 값으로 채운다.</li>
     *   <li>잠그지 않고 읽은 뒤 아직 flush하지 않은 변경이 있으면 refresh로 그 변경을 지우지 않는다.
     *       flush 없이 행 잠금만 잡고 현재 값을 그대로 쓴다. 이 변경은 잠금 전에 읽은 값에서 나왔으므로, 그사이 다른
     *       트랜잭션이 경험치·부화 시각을 커밋했다면 그 값은 반영되지 않고 이 트랜잭션의 값으로 덮어써진다.
     *       캐릭터 변경은 이 메서드로 잠근 뒤에 해야 한다.</li>
     * </ul>
     */
    private Character getCharacterForUpdate(Long userId) {
        SessionImplementor session = entityManager.unwrap(SessionImplementor.class);
        PersistenceContext persistenceContext = session.getPersistenceContextInternal();
        // 영속성 컨텍스트만 확인하고 DB는 조회하지 않는다.
        Map.Entry<Object, EntityEntry> managed = findManagedCharacter(persistenceContext, userId);
        if (managed == null) {
            return characterRepository.findByUserIdForUpdate(userId).stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.CHARACTER_NOT_FOUND));
        }
        Character character = (Character) managed.getKey();
        EntityEntry entry = managed.getValue();
        if (holdsRowLock(entry.getLockMode())) {
            return character;
        }
        if (hasUnflushedChanges(entry, character, session)) {
            entityManager.lock(character, LockModeType.PESSIMISTIC_WRITE);
            return character;
        }
        entityManager.refresh(character, LockModeType.PESSIMISTIC_WRITE);
        return character;
    }

    /** 영속성 컨텍스트에서 사용자의 캐릭터를 찾는다. 여럿이면 잠금 조회와 같이 ID가 가장 작은 것이다. */
    private static Map.Entry<Object, EntityEntry> findManagedCharacter(PersistenceContext persistenceContext, Long userId) {
        Map.Entry<Object, EntityEntry> found = null;
        for (Map.Entry<Object, EntityEntry> managed : persistenceContext.reentrantSafeEntityEntries()) {
            if (managed.getKey() instanceof Character character && userId.equals(character.getUserId())
                && (found == null || character.getId() < ((Character) found.getKey()).getId())) {
                found = managed;
            }
        }
        return found;
    }

    /**
     * 이 트랜잭션이 캐릭터 행의 배타(X) 잠금을 이미 가졌는지 Hibernate가 엔티티에 기록한 잠금 모드로 판단한다.
     * PESSIMISTIC_WRITE·PESSIMISTIC_FORCE_INCREMENT는 잠금 조회로 읽은 것이고, WRITE는 이 트랜잭션이 그 행에
     * UPDATE·INSERT를 실행한 것이다(Hibernate가 UPDATE 뒤 잠금 모드를 WRITE로 바꾼다). InnoDB는 그 X 잠금을
     * 트랜잭션 끝까지 유지하므로 영속성 컨텍스트의 값이 곧 DB 행의 최신 값이다.
     */
    private static boolean holdsRowLock(LockMode lockMode) {
        return lockMode == LockMode.WRITE
            || lockMode == LockMode.PESSIMISTIC_WRITE
            || lockMode == LockMode.PESSIMISTIC_FORCE_INCREMENT;
    }

    /** 읽어 둔 상태와 현재 값을 비교한다. 읽기 전용 엔티티는 읽어 둔 상태가 없고 flush되지도 않으므로 변경이 없다고 본다. */
    private static boolean hasUnflushedChanges(EntityEntry entry, Character character, SessionImplementor session) {
        Object[] loadedState = entry.getLoadedState();
        if (loadedState == null) {
            return false;
        }
        EntityPersister persister = entry.getPersister();
        return persister.findDirty(persister.getValues(character), loadedState, character, session) != null;
    }

    private void requireChild(Long userId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.CHILD) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    static String normalizeName(String name) {
        if (name == null) {
            throw new BusinessException(ErrorCode.INVALID_CHARACTER_NAME);
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 30) {
            throw new BusinessException(ErrorCode.INVALID_CHARACTER_NAME);
        }
        return trimmed;
    }

    private static EquipSlot parseSlot(String raw, ErrorCode invalid, boolean optional) {
        if (raw == null || raw.isBlank()) {
            if (optional) {
                return null;
            }
            throw new BusinessException(invalid);
        }
        try {
            return EquipSlot.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(invalid);
        }
    }

    private static String normalizeIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        try {
            return UUID.fromString(idempotencyKey.trim()).toString();
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
    }

    private static OffsetDateTime utc(LocalDateTime time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
