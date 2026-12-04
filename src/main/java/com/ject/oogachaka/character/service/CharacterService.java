package com.ject.oogachaka.character.service;

import com.ject.oogachaka.character.config.CharacterExpProperties;
import com.ject.oogachaka.character.dto.CharacterCreateResponse;
import com.ject.oogachaka.character.dto.CharacterDetailResponse;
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
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 캐릭터 생성·조회·이름·인벤토리·장착과 소품 1회 구매, 경험치 가산.
 * 미션 보상받기 화면은 구현하지 않는다. 지급 쪽은 grantMissionExp 또는 increaseExp를 호출한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CharacterService {

    static final String PURCHASE_SCOPE = "CHARACTER_ITEM_PURCHASE";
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

    /**
     * 자녀의 첫 캐릭터를 만든다. 사용자 행 잠금으로 같은 사용자의 생성 요청을 직렬화하고, 잠금 조회로 먼저 커밋된 캐릭터를 확인한다.
     * READ COMMITTED로 실행한다. 사용자 ID 인덱스가 없어 잠금 조회가 테이블을 훑어도 조건에 맞지 않는 행의 잠금은 풀고
     * 간격 잠금(gap lock)도 잡지 않으므로, 서로 다른 사용자의 동시 생성이 데드락에 빠지지 않는다.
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
     * READ COMMITTED로 실행한다. 사용자 ID 인덱스가 없는 잠금 조회가 간격 잠금을 잡지 않아 다른 사용자의 생성·장착과 데드락이 나지 않는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CharacterNameResponse rename(Long userId, String name) {
        requireChild(userId);
        userService.lockUser(userId);
        Character character = getCharacterForUpdate(userId);
        character.rename(normalizeName(name));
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
     * 보상받기에서 호출한다. 금액은 설정의 미션당 경험치다.
     * 단계가 바뀌면 evolved가 true이고, 알을 벗어나면 hatchedAt을 한 번 기록한다.
     * 이 메서드가 연 트랜잭션 안에서만 호출한다. 바깥 트랜잭션에서 캐릭터를 먼저 읽은 뒤 부르면 증가분이 유실될 수 있다.
     */
    @Transactional
    public ExpIncreaseResult grantMissionExp(Long userId) {
        return increaseExp(userId, characterExpProperties.getExpPerMission());
    }

    /**
     * 지정한 양만큼 누적 경험치를 올리고, 설정의 임계값에 따라 단계를 맞춘다. amount는 1 이상이다.
     * 사용자 행을 잠근 뒤 잠금 조회로 캐릭터를 읽는다. 영속성 컨텍스트에 이미 일반 조회로 올라온 캐릭터는
     * 잠금 쿼리가 필드를 최신 커밋 값으로 바꾸지 않을 수 있어, 그 경험치에 더하면 앞선 증가분이 사라진다.
     * refresh로 그 값을 덮으면 이 트랜잭션의 미반영 변경도 지워지므로 하지 않는다.
     * 호출자는 캐릭터를 읽기 전에 이 메서드를 부르거나, 이 메서드가 새 트랜잭션을 열게 한다.
     */
    @Transactional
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

    /** 사용자 행을 잠근 뒤 호출한다. 일반 조회는 잠금 전 스냅샷을 읽으므로 잠금 조회로 최신 경험치를 읽는다. */
    private Character getCharacterForUpdate(Long userId) {
        return characterRepository.findByUserIdForUpdate(userId).stream()
            .findFirst()
            .orElseThrow(() -> new BusinessException(ErrorCode.CHARACTER_NOT_FOUND));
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
