package com.ject.oogachaka.market.service;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.idempotency.IdempotencyService;
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.global.utils.PageRequests;
import com.ject.oogachaka.market.dto.MarketFulfillResponse;
import com.ject.oogachaka.market.dto.MarketItemResponse;
import com.ject.oogachaka.market.dto.MarketOrderResponse;
import com.ject.oogachaka.market.dto.MarketPurchaseResponse;
import com.ject.oogachaka.market.entity.MarketProduct;
import com.ject.oogachaka.market.entity.OrderHist;
import com.ject.oogachaka.market.enums.OrderStatus;
import com.ject.oogachaka.market.repository.MarketProductRepository;
import com.ject.oogachaka.market.repository.OrderHistRepository;
import com.ject.oogachaka.market.service.MarketProductJson.ProductFields;
import com.ject.oogachaka.market.service.MarketProductJson.ProductPatch;
import com.ject.oogachaka.market.storage.ImageStorage;
import com.ject.oogachaka.market.storage.ImageStorage.StoredImage;
import com.ject.oogachaka.market.storage.MarketImages;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.service.PointLedgerEntry;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.user.service.UserService;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 가족 보상 상품과 구매 이력. 포인트 차감은 PointService에 맡기고, 같은 상품은 자녀당 한 번만 산다.
 * 상품 사진은 ImageStorage에 두고 응답에는 조회 경로만 넣는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MarketService {

    static final String PURCHASE_SCOPE = "MARKET_ITEM_PURCHASE";
    private static final Sort NEWEST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final MarketProductRepository marketProductRepository;
    private final OrderHistRepository orderHistRepository;
    private final FamilyMemberRepository familyMemberRepository;
    private final FamilyService familyService;
    private final UserService userService;
    private final PointService pointService;
    private final IdempotencyService idempotencyService;
    private final ImageStorage imageStorage;
    private final ObjectMapper objectMapper;

    @Transactional
    public MarketItemResponse create(Long userId, byte[] requestJson, byte[] image, String imageType) {
        FamilyMember parent = requireParent(userId);
        ProductFields fields = MarketProductJson.parseCreate(objectMapper, requestJson);
        String contentType = MarketImages.requireImage(image, imageType);
        userService.lockUser(userId);
        if (marketProductRepository.countByFamilyIdAndActiveTrue(parent.getFamilyId()) >= MarketImages.MAX_ACTIVE_ITEMS) {
            throw new BusinessException(ErrorCode.MAX_ITEMS_EXCEEDED);
        }
        MarketProduct product = marketProductRepository.save(MarketProduct.create(
            parent.getFamilyId(), userId, fields.name(), fields.description(), fields.price(), fields.purchaseMessage()));
        imageStorage.store(itemKey(product.getId()), image, contentType);
        product.assignImageUrl(itemPath(product.getId()));
        return MarketItemResponse.from(product);
    }

    public PageResponse<MarketItemResponse> list(Long userId, Integer page, Integer size, String isActive) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        boolean active = parseActive(isActive);
        if (member.getFamilyRole() == FamilyRole.CHILD && !active) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        Page<MarketProduct> products = marketProductRepository.findByFamilyIdAndActive(
            member.getFamilyId(), active, PageRequests.of(page, size, NEWEST));
        return PageResponse.of(products.getContent().stream().map(MarketItemResponse::from).toList(), products);
    }

    public MarketItemResponse get(Long userId, Long itemId) {
        return MarketItemResponse.from(visibleProduct(userId, itemId));
    }

    @Transactional
    public MarketItemResponse update(Long userId, Long itemId, byte[] requestJson, byte[] image, String imageType) {
        FamilyMember parent = requireParent(userId);
        if (itemId == null || itemId < 1) {
            throw new BusinessException(ErrorCode.INVALID_ITEM_ID);
        }
        ProductPatch patch = MarketProductJson.parseUpdate(objectMapper, requestJson);
        String contentType = image == null ? null : MarketImages.requireImage(image, imageType);
        MarketProduct product = marketProductRepository.findByIdForUpdate(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND));
        requireSameFamily(parent, product.getFamilyId());
        boolean changed = applyPatch(parent, product, patch);
        if (contentType != null) {
            imageStorage.store(itemKey(product.getId()), image, contentType);
            changed = true;
        }
        if (!changed) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        // updatedAt은 flush 때 채워진다. 응답이 이전 시각을 반환하지 않도록 먼저 쓴다.
        marketProductRepository.saveAndFlush(product);
        return MarketItemResponse.from(product);
    }

    /** 판매 중지. 이미 중지된 상품은 없는 상품으로 응답한다. */
    @Transactional
    public void deactivate(Long userId, Long itemId) {
        FamilyMember parent = requireParent(userId);
        MarketProduct product = requireFamilyProduct(parent, itemId);
        if (!product.isActive()) {
            throw new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND);
        }
        product.changeActive(false);
    }

    @Transactional
    public MarketPurchaseResponse purchase(Long userId, Long itemId, Long expectedPrice, String idempotencyKey) {
        FamilyMember child = requireChild(userId);
        if (itemId == null || itemId < 1 || expectedPrice == null || expectedPrice < 1) {
            throw new BusinessException(ErrorCode.INVALID_PURCHASE_REQUEST);
        }
        String key = normalizeIdempotencyKey(idempotencyKey);
        return idempotencyService.execute(userId, PURCHASE_SCOPE, key, itemId + ":" + expectedPrice,
            MarketPurchaseResponse.class, () -> purchaseOnce(child, itemId, expectedPrice));
    }

    public PageResponse<MarketOrderResponse> listOrders(Long userId, Integer page, Integer size, String status) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        OrderStatus orderStatus = parseStatus(status);
        List<Long> buyers = member.getFamilyRole() == FamilyRole.PARENT
            ? familyMemberRepository.findAllByFamilyIdAndFamilyRole(member.getFamilyId(), FamilyRole.CHILD).stream()
                .map(FamilyMember::getUserId).toList()
            : List.of(userId);
        var pageable = PageRequests.of(page, size, NEWEST);
        if (buyers.isEmpty()) {
            return new PageResponse<>(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0);
        }
        Page<OrderHist> orders = orderStatus == null
            ? orderHistRepository.findByUserIdInAndMarketProductIdIsNotNull(buyers, pageable)
            : orderHistRepository.findByUserIdInAndMarketProductIdIsNotNullAndStatus(buyers, orderStatus, pageable);
        return PageResponse.of(orders.getContent().stream().map(MarketOrderResponse::from).toList(), orders);
    }

    @Transactional
    public MarketFulfillResponse fulfill(Long userId, Long orderId) {
        FamilyMember parent = requireParent(userId);
        if (orderId == null || orderId < 1) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_ID);
        }
        OrderHist order = orderHistRepository.findByIdForUpdate(orderId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ORDER_NOT_FOUND));
        if (order.getMarketProductId() == null || order.getStatus() == null) {
            throw new BusinessException(ErrorCode.ORDER_NOT_FULFILLABLE);
        }
        MarketProduct product = marketProductRepository.findById(order.getMarketProductId())
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ORDER_NOT_FOUND));
        requireSameFamily(parent, product.getFamilyId());
        if (order.getStatus() != OrderStatus.FULFILLED) {
            order.fulfill(userId, LocalDateTime.now(ZoneOffset.UTC));
        }
        return MarketFulfillResponse.from(order);
    }

    public StoredImage loadItemImage(Long userId, Long itemId) {
        MarketProduct product = visibleProduct(userId, itemId);
        return requireStored(itemKey(product.getId()), ErrorCode.MARKET_ITEM_NOT_FOUND);
    }

    public StoredImage loadOrderImage(Long userId, Long orderId) {
        if (orderId == null || orderId < 1) {
            throw new BusinessException(ErrorCode.INVALID_ORDER_ID);
        }
        OrderHist order = orderHistRepository.findById(orderId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ORDER_NOT_FOUND));
        if (order.getMarketProductId() == null) {
            throw new BusinessException(ErrorCode.MARKET_ORDER_NOT_FOUND);
        }
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        MarketProduct product = marketProductRepository.findById(order.getMarketProductId())
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ORDER_NOT_FOUND));
        if (!member.getUserId().equals(order.getUserId())) {
            if (member.getFamilyRole() != FamilyRole.PARENT) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
            requireSameFamily(member, product.getFamilyId());
        }
        return requireStored(orderKey(order.getId()), ErrorCode.MARKET_ORDER_NOT_FOUND);
    }

    private MarketPurchaseResponse purchaseOnce(FamilyMember child, Long itemId, Long expectedPrice) {
        userService.lockUser(child.getUserId());
        MarketProduct product = marketProductRepository.findByIdForUpdate(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND));
        requireSameFamily(child, product.getFamilyId());
        if (!product.isActive()) {
            throw new BusinessException(ErrorCode.ITEM_NOT_FOR_SALE);
        }
        if (product.getPrice() != expectedPrice) {
            throw new BusinessException(ErrorCode.PRICE_CHANGED);
        }
        if (!orderHistRepository.findByUserIdAndMarketProductIdForUpdate(child.getUserId(), product.getId()).isEmpty()) {
            throw new BusinessException(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED);
        }
        OrderHist order = orderHistRepository.save(OrderHist.createMarketOrder(
            child.getUserId(), product.getId(), product.getName(), product.getPrice(), product.getPurchaseMessage()));
        String snapshotKey = orderKey(order.getId());
        imageStorage.copy(itemKey(product.getId()), snapshotKey);
        order.assignImageUrl(orderPath(order.getId()));
        try {
            PointLedgerEntry ledger = pointService.spend(child.getUserId(), product.getPrice(), PointReason.MARKET_PURCHASE,
                PointReferenceType.MARKET, order.getId());
            return MarketPurchaseResponse.of(order, ledger.balance());
        } catch (RuntimeException exception) {
            imageStorage.delete(snapshotKey);
            throw exception;
        }
    }

    private boolean applyPatch(FamilyMember parent, MarketProduct product, ProductPatch patch) {
        boolean changed = false;
        if (patch.namePresent() && !patch.name().equals(product.getName())) {
            product.rename(patch.name());
            changed = true;
        }
        if (patch.pricePresent() && patch.price() != product.getPrice()) {
            product.changePrice(patch.price());
            changed = true;
        }
        if (patch.descriptionPresent() && !java.util.Objects.equals(patch.description(), product.getDescription())) {
            product.changeDescription(patch.description());
            changed = true;
        }
        if (patch.messagePresent() && !java.util.Objects.equals(patch.purchaseMessage(), product.getPurchaseMessage())) {
            product.changePurchaseMessage(patch.purchaseMessage());
            changed = true;
        }
        if (patch.activePresent() && patch.active() != product.isActive()) {
            if (patch.active()
                && marketProductRepository.countByFamilyIdAndActiveTrue(parent.getFamilyId()) >= MarketImages.MAX_ACTIVE_ITEMS) {
                throw new BusinessException(ErrorCode.MAX_ITEMS_EXCEEDED);
            }
            product.changeActive(patch.active());
            changed = true;
        }
        return changed;
    }

    private MarketProduct visibleProduct(Long userId, Long itemId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        MarketProduct product = requireFamilyProduct(member, itemId);
        if (member.getFamilyRole() == FamilyRole.CHILD && !product.isActive()) {
            throw new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND);
        }
        return product;
    }

    private MarketProduct requireFamilyProduct(FamilyMember member, Long itemId) {
        if (itemId == null || itemId < 1) {
            throw new BusinessException(ErrorCode.INVALID_ITEM_ID);
        }
        MarketProduct product = marketProductRepository.findById(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND));
        requireSameFamily(member, product.getFamilyId());
        return product;
    }

    private static void requireSameFamily(FamilyMember member, Long familyId) {
        if (!member.getFamilyId().equals(familyId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private FamilyMember requireParent(Long userId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.PARENT) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return member;
    }

    private FamilyMember requireChild(Long userId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.CHILD) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return member;
    }

    private StoredImage requireStored(String key, ErrorCode missing) {
        StoredImage image = imageStorage.load(key);
        if (image == null) {
            throw new BusinessException(missing);
        }
        return image;
    }

    private static boolean parseActive(String isActive) {
        if (isActive == null || isActive.isBlank()) {
            return true;
        }
        if ("true".equalsIgnoreCase(isActive)) {
            return true;
        }
        if ("false".equalsIgnoreCase(isActive)) {
            return false;
        }
        throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
    }

    private static OrderStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return OrderStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
    }

    private static String normalizeIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_PURCHASE_REQUEST);
        }
        try {
            return UUID.fromString(idempotencyKey.trim()).toString();
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_PURCHASE_REQUEST);
        }
    }

    private static String itemKey(Long itemId) {
        return "market-items/" + itemId;
    }

    private static String orderKey(Long orderId) {
        return "market-orders/" + orderId;
    }

    static String itemPath(Long itemId) {
        return "/api/v1/images/market-items/" + itemId;
    }

    static String orderPath(Long orderId) {
        return "/api/v1/images/market-orders/" + orderId;
    }
}
