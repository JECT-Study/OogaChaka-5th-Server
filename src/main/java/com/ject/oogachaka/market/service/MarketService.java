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
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 가족 보상 상품과 구매 이력. 포인트 차감은 PointService에 맡기고, 같은 상품은 자녀당 한 번만 산다.
 * 상품 사진은 ImageStorage에 두고 응답에는 조회 경로만 넣는다.
 *
 * <p>사진은 저장할 때마다 새 버전 키에 두고, DB의 이미지 경로({@code ...?v={version}})가 그 키를 가리킨다.
 * 조회와 구매 스냅샷 복사는 DB에 커밋된 경로의 키만 쓴다. 이번 요청이 만든 파일은 롤백되면 지우고,
 * 교체된 이전 파일은 커밋된 뒤에만 지운다. 그래서 파일 저장·삭제는 트랜잭션 안에서만 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MarketService {

    static final String PURCHASE_SCOPE = "MARKET_ITEM_PURCHASE";
    private static final String ITEM_IMAGE_PATH = "/api/v1/images/market-items/";
    private static final String ORDER_IMAGE_PATH = "/api/v1/images/market-orders/";
    private static final String ITEM_IMAGE_KEY = "market-items/";
    private static final String ORDER_IMAGE_KEY = "market-orders/";
    private static final String VERSION_PARAMETER = "?v=";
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
    private final EntityManager entityManager;

    /**
     * 상품 등록. 컨트롤러에서 바깥 트랜잭션 없이 호출되며 READ COMMITTED 트랜잭션으로 실행한다.
     * 같은 가족의 등록·재활성화는 가족 행 잠금으로 직렬화하고, 잠금 뒤 일반 조회로 최신 판매 중 상품 수를 센다.
     * 간격 잠금이 없어 서로 다른 가족의 동시 등록이 INSERT에서 데드락을 내지 않는다.
     * 이미 열린 트랜잭션에 참여하면 바깥 격리 수준을 따르므로, 바깥이 REPEATABLE READ면 상한 검사가 스냅샷 값을 볼 수 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MarketItemResponse create(Long userId, byte[] requestJson, byte[] image, String imageType) {
        FamilyMember parent = requireParent(userId);
        ProductFields fields = MarketProductJson.parseCreate(objectMapper, requestJson);
        String contentType = MarketImages.requireImage(image, imageType);
        // 같은 가족의 다른 부모와 등록·재활성화가 겹치지 않도록 가족 행을 잠근 뒤 센다.
        familyService.lockFamily(parent.getFamilyId());
        requireActiveSlot(parent.getFamilyId());
        MarketProduct product = marketProductRepository.save(MarketProduct.create(
            parent.getFamilyId(), userId, fields.name(), fields.description(), fields.price(), fields.purchaseMessage()));
        String version = newImageVersion();
        storeNewImage(itemKey(product.getId(), version), image, contentType);
        product.assignImageUrl(itemPath(product.getId(), version));
        // 이미지 경로는 insert 뒤에 채우므로 updatedAt이 바뀐다. 응답이 이후 조회와 같도록 먼저 쓴다.
        marketProductRepository.saveAndFlush(product);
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
        return MarketItemResponse.from(visibleProduct(familyService.getFamilyMemberByUserId(userId), itemId));
    }

    /**
     * 상품 수정. 재활성화는 등록과 같은 가족 잠금 뒤 판매 중 상품 수를 세므로 등록과 같이 READ COMMITTED로 실행한다.
     * 이미 열린 트랜잭션에 참여할 때의 동작은 {@link #create}와 같다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MarketItemResponse update(Long userId, Long itemId, byte[] requestJson, byte[] image, String imageType) {
        FamilyMember parent = requireParent(userId);
        if (itemId == null || itemId < 1) {
            throw new BusinessException(ErrorCode.INVALID_ITEM_ID);
        }
        ProductPatch patch = MarketProductJson.parseUpdate(objectMapper, requestJson);
        String contentType = image == null ? null : MarketImages.requireImage(image, imageType);
        if (patch.activePresent() && patch.active()) {
            // 재활성화는 등록과 같은 가족 잠금을 쓴다. 상품 잠금보다 먼저 잡아 등록과 잠금 순서를 맞춘다.
            familyService.lockFamily(parent.getFamilyId());
        }
        MarketProduct product = marketProductRepository.findByIdForUpdate(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND));
        requireSameFamily(parent, product.getFamilyId());
        boolean changed = applyPatch(parent, product, patch);
        if (contentType != null) {
            String previousKey = itemKey(product);
            String version = newImageVersion();
            storeNewImage(itemKey(product.getId(), version), image, contentType);
            product.assignImageUrl(itemPath(product.getId(), version));
            if (previousKey != null) {
                deleteImageAfterCommit(previousKey);
            }
            changed = true;
        }
        if (!changed) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        // updatedAt은 flush 때 채워진다. 응답이 이전 시각을 반환하지 않도록 먼저 쓴다.
        marketProductRepository.saveAndFlush(product);
        return MarketItemResponse.from(product);
    }

    /**
     * 판매 중지. 이미 중지된 상품은 없는 상품으로 응답한다.
     * 상품 행을 잠근 뒤 최신 값을 읽는다. 잠금 없이 읽으면 동시에 커밋된 수정(사진 경로 등)을 이전 값으로 덮어쓴다.
     */
    @Transactional
    public void deactivate(Long userId, Long itemId) {
        FamilyMember parent = requireParent(userId);
        if (itemId == null || itemId < 1) {
            throw new BusinessException(ErrorCode.INVALID_ITEM_ID);
        }
        MarketProduct product = marketProductRepository.findByIdForUpdate(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND));
        requireSameFamily(parent, product.getFamilyId());
        if (!product.isActive()) {
            throw new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND);
        }
        product.changeActive(false);
    }

    /**
     * 자녀의 상품 구매. 컨트롤러에서 바깥 트랜잭션 없이 호출되며 READ COMMITTED 트랜잭션으로 실행한다.
     * 같은 자녀의 요청은 사용자 행 잠금으로 직렬화하고, 일반 조회가 매번 최신 커밋을 보므로 멱등 기록은 잠금 없이 읽는다.
     * READ COMMITTED는 간격 잠금(gap lock)을 쓰지 않고 조건에 맞지 않은 행의 잠금을 바로 풀어,
     * 서로 다른 자녀가 동시에 사도 멱등 기록·주문 이력의 INSERT끼리 데드락이 나지 않는다.
     *
     * <p>이미 열린 트랜잭션 안에서 호출되면 그 트랜잭션에 참여하고 격리 수준은 바깥 것을 따른다(기본 설정은 격리 수준 불일치를 검사하지 않는다).
     * 바깥이 REPEATABLE READ면 위 데드락 방지가 적용되지 않고, 같은 키의 겹친 재요청은 저장된 응답 대신 중복 구매(409)로 거절될 수 있다.
     * 어느 경우에도 같은 상품의 중복 구매와 포인트 이중 차감은 사용자·상품 행 잠금과 주문 잠금 조회로 막힌다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MarketPurchaseResponse purchase(Long userId, Long itemId, Long expectedPrice, String idempotencyKey) {
        FamilyMember child = requireChild(userId);
        if (itemId == null || itemId < 1 || expectedPrice == null || expectedPrice < 1) {
            throw new BusinessException(ErrorCode.INVALID_PURCHASE_REQUEST);
        }
        String key = normalizeIdempotencyKey(idempotencyKey);
        // 같은 키의 동시 재요청이 앞선 구매의 커밋을 기다렸다가 저장된 응답을 받도록 기록 조회 전에 사용자 행을 잠근다.
        userService.lockUser(userId);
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
            // DB 컬럼이 DATETIME(6)이라 마이크로초까지만 남는다. 첫 응답이 이후 조회와 같도록 미리 자른다.
            order.fulfill(userId, LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS));
        }
        return MarketFulfillResponse.from(order);
    }

    public StoredImage loadItemImage(Long userId, Long itemId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        MarketProduct product = visibleProduct(member, itemId);
        StoredImage image = loadStored(itemKey(product));
        if (image != null) {
            return image;
        }
        // 같은 트랜잭션의 영속성 컨텍스트나 REPEATABLE READ 스냅샷은 교체 전 경로를 들고 있을 수 있다.
        // 잠금 조회로 커밋된 최신 행을 다시 채운 뒤 새 키를 읽는다.
        // 새 사진과 함께 판매 중지가 커밋됐을 수 있으므로 다시 채운 행으로 공개 조건을 한 번 더 확인한다.
        MarketProduct latest = reloadProduct(product);
        requireVisible(member, latest);
        return requireStored(itemKey(latest), ErrorCode.MARKET_ITEM_NOT_FOUND);
    }

    /** 관리 중이면 공유 잠금으로 다시 채워 현재 커밋된 경로를 읽는다. 아니면 저장소에서 다시 찾는다. */
    private MarketProduct reloadProduct(MarketProduct product) {
        if (entityManager.contains(product)) {
            entityManager.refresh(product, LockModeType.PESSIMISTIC_READ);
            return product;
        }
        return marketProductRepository.findById(product.getId()).orElse(product);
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
        return requireStored(orderKey(order), ErrorCode.MARKET_ORDER_NOT_FOUND);
    }

    /** purchase가 사용자 행을 잠근 뒤 호출한다. */
    private MarketPurchaseResponse purchaseOnce(FamilyMember child, Long itemId, Long expectedPrice) {
        MarketProduct product = marketProductRepository.findByIdForUpdate(itemId)
            .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND));
        requireSameFamily(child, product.getFamilyId());
        boolean purchased = !orderHistRepository
            .findByUserIdAndMarketProductIdForUpdate(child.getUserId(), product.getId()).isEmpty();
        if (!product.isActive()) {
            // 이미 산 뒤 판매 중지된 상품은 새 키로 다시 사도 판매 중지가 아니라 중복 구매로 알린다.
            throw new BusinessException(purchased ? ErrorCode.MARKET_ITEM_ALREADY_PURCHASED : ErrorCode.ITEM_NOT_FOR_SALE);
        }
        if (product.getPrice() != expectedPrice) {
            throw new BusinessException(ErrorCode.PRICE_CHANGED);
        }
        if (purchased) {
            throw new BusinessException(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED);
        }
        // 경로가 없거나 파일이 없으면 차감·주문 전에 거절한다. 비버전 경로(이관 전 데이터)도 구매하지 않는다.
        // 읽은 사진은 스냅샷에 그대로 쓴다. 상품 행을 잠근 뒤 읽었으므로 커밋된 최신 사진이다.
        StoredImage source = loadStored(itemKey(product));
        if (source == null) {
            throw new BusinessException(ErrorCode.ITEM_NOT_FOR_SALE);
        }
        OrderHist order = orderHistRepository.save(OrderHist.createMarketOrder(
            child.getUserId(), product.getId(), product.getName(), product.getPrice(), product.getPurchaseMessage()));
        PointLedgerEntry ledger = pointService.spend(child.getUserId(), product.getPrice(), PointReason.MARKET_PURCHASE,
            PointReferenceType.MARKET, order.getId());
        String version = newImageVersion();
        storeNewImage(orderKey(order.getId(), version), source.content(), source.contentType());
        order.assignImageUrl(orderPath(order.getId(), version));
        return MarketPurchaseResponse.of(order, ledger.balance());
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
            if (patch.active()) {
                requireActiveSlot(parent.getFamilyId());
            }
            product.changeActive(patch.active());
            changed = true;
        }
        return changed;
    }

    /** READ COMMITTED 트랜잭션에서 가족 행을 잠근 뒤 호출한다. */
    private void requireActiveSlot(Long familyId) {
        if (marketProductRepository.countByFamilyIdAndActiveTrue(familyId) >= MarketImages.MAX_ACTIVE_ITEMS) {
            throw new BusinessException(ErrorCode.MAX_ITEMS_EXCEEDED);
        }
    }

    private MarketProduct visibleProduct(FamilyMember member, Long itemId) {
        MarketProduct product = requireFamilyProduct(member, itemId);
        requireVisible(member, product);
        return product;
    }

    /** 자녀에게는 판매 중 상품만 보인다. 부모는 판매 중지 상품도 본다. */
    private static void requireVisible(FamilyMember member, MarketProduct product) {
        if (member.getFamilyRole() == FamilyRole.CHILD && !product.isActive()) {
            throw new BusinessException(ErrorCode.MARKET_ITEM_NOT_FOUND);
        }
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
        StoredImage image = loadStored(key);
        if (image == null) {
            throw new BusinessException(missing);
        }
        return image;
    }

    private StoredImage loadStored(String key) {
        return key == null ? null : imageStorage.load(key);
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

    /** 새 키에 저장한다. 저장 전에 롤백 정리를 걸어 저장 도중 실패해도 남은 파일을 지운다. */
    private void storeNewImage(String key, byte[] content, String contentType) {
        deleteImageOnRollback(key);
        imageStorage.store(key, content, contentType);
    }

    /** 이번 요청이 만든 파일은 트랜잭션이 롤백되면 지운다. 결과를 모르는 완료(STATUS_UNKNOWN)는 참조될 수 있어 남긴다. */
    private void deleteImageOnRollback(String key) {
        registerImageCleanup(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    deleteQuietly(key);
                }
            }
        });
    }

    /** 교체된 이전 파일은 새 경로가 커밋된 뒤에만 지운다. 롤백되면 DB가 여전히 이 파일을 가리킨다. */
    private void deleteImageAfterCommit(String key) {
        registerImageCleanup(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteQuietly(key);
            }
        });
    }

    /** 트랜잭션 밖에서는 정리를 걸 곳이 없어 파일을 만들기 전에 거절한다. */
    private static void registerImageCleanup(TransactionSynchronization synchronization) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("상품 이미지 파일은 트랜잭션 안에서만 저장·삭제한다.");
        }
        TransactionSynchronizationManager.registerSynchronization(synchronization);
    }

    /** 트랜잭션이 끝난 뒤라 실패를 요청 결과로 돌릴 수 없다. 참조 없는 파일이 남는 것이므로 기록만 한다. */
    private void deleteQuietly(String key) {
        try {
            imageStorage.delete(key);
        } catch (RuntimeException exception) {
            log.warn("상품 이미지 파일을 지우지 못했습니다. key={}", key, exception);
        }
    }

    private static String newImageVersion() {
        return UUID.randomUUID().toString();
    }

    private static String itemKey(Long itemId, String version) {
        return ITEM_IMAGE_KEY + itemId + "/" + version;
    }

    private static String orderKey(Long orderId, String version) {
        return ORDER_IMAGE_KEY + orderId + "/" + version;
    }

    static String itemPath(Long itemId, String version) {
        return ITEM_IMAGE_PATH + itemId + VERSION_PARAMETER + version;
    }

    static String orderPath(Long orderId, String version) {
        return ORDER_IMAGE_PATH + orderId + VERSION_PARAMETER + version;
    }

    /** DB에 커밋된 상품 이미지 경로가 가리키는 저장 키. 경로가 없거나 형식이 다르면 null이다. */
    private static String itemKey(MarketProduct product) {
        String version = version(product.getImageUrl(), ITEM_IMAGE_PATH + product.getId());
        return version == null ? null : itemKey(product.getId(), version);
    }

    /** DB에 커밋된 주문 스냅샷 경로가 가리키는 저장 키. 경로가 없거나 형식이 다르면 null이다. */
    private static String orderKey(OrderHist order) {
        String version = version(order.getProductImageUrl(), ORDER_IMAGE_PATH + order.getId());
        return version == null ? null : orderKey(order.getId(), version);
    }

    private static String version(String imagePath, String pathPrefix) {
        String prefix = pathPrefix + VERSION_PARAMETER;
        if (imagePath == null || !imagePath.startsWith(prefix)) {
            return null;
        }
        String version = imagePath.substring(prefix.length());
        try {
            return UUID.fromString(version).toString().equals(version) ? version : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
