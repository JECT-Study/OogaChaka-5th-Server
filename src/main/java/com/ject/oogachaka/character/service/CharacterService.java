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

    @Transactional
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

    @Transactional
    public CharacterNameResponse rename(Long userId, String name) {
        requireChild(userId);
        Character character = getCharacter(userId);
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

    @Transactional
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

    @Transactional
    public CharacterPurchaseResponse purchase(Long userId, Long itemId, Long expectedPrice, String idempotencyKey) {
        requireChild(userId);
        if (itemId == null || itemId <= 0 || expectedPrice == null || expectedPrice <= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String key = normalizeIdempotencyKey(idempotencyKey);
        return idempotencyService.execute(userId, PURCHASE_SCOPE, key, itemId + ":" + expectedPrice,
            CharacterPurchaseResponse.class,
            () -> purchaseOnce(userId, itemId, expectedPrice));
    }

    /**
     * 보상받기에서 호출한다. 금액은 설정의 미션당 경험치다.
     * 단계가 바뀌면 evolved가 true이고, 알을 벗어나면 hatchedAt을 한 번 기록한다.
     */
    @Transactional
    public ExpIncreaseResult grantMissionExp(Long userId) {
        return increaseExp(userId, characterExpProperties.getExpPerMission());
    }

    /** 지정한 양만큼 누적 경험치를 올리고, 설정의 임계값에 따라 단계를 맞춘다. amount는 1 이상이다. */
    @Transactional
    public ExpIncreaseResult increaseExp(Long userId, int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("경험치는 1 이상이어야 합니다.");
        }
        userService.lockUser(userId);
        Character character = getCharacter(userId);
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

    private CharacterPurchaseResponse purchaseOnce(Long userId, Long itemId, Long expectedPrice) {
        userService.lockUser(userId);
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
