package com.ject.oogachaka.market.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.idempotency.IdempotencyService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.market.dto.MarketPurchaseResponse;
import com.ject.oogachaka.market.entity.MarketProduct;
import com.ject.oogachaka.market.entity.OrderHist;
import com.ject.oogachaka.market.enums.OrderStatus;
import com.ject.oogachaka.market.repository.MarketProductRepository;
import com.ject.oogachaka.market.repository.OrderHistRepository;
import com.ject.oogachaka.market.storage.ImageStorage;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.service.PointLedgerEntry;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * 상품 상한, 1회 구매, 가격 불일치, 지급 완료의 멱등, 이미지 버전 키와 트랜잭션 완료에 따른 파일 정리를 검증한다.
 * 저장소와 포인트는 목 객체이고, 트랜잭션 완료는 등록된 동기화를 직접 호출해 흉내 낸다.
 */
@ExtendWith(MockitoExtension.class)
class MarketServiceTest {

    private static final String KEY = "11111111-1111-1111-1111-111111111111";
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1};
    private static final String OLD_VERSION = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String OLD_ITEM_KEY = "market-items/301/" + OLD_VERSION;

    @Mock
    private MarketProductRepository marketProductRepository;
    @Mock
    private OrderHistRepository orderHistRepository;
    @Mock
    private FamilyMemberRepository familyMemberRepository;
    @Mock
    private FamilyService familyService;
    @Mock
    private UserService userService;
    @Mock
    private PointService pointService;
    @Mock
    private IdempotencyService idempotencyService;
    @Mock
    private ImageStorage imageStorage;
    @Mock
    private EntityManager entityManager;

    private MarketService marketService;

    @BeforeEach
    void setUp() {
        marketService = new MarketService(marketProductRepository, orderHistRepository, familyMemberRepository, familyService,
            userService, pointService, idempotencyService, imageStorage, JsonMapper.builder().build(), entityManager);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void long_범위를_넘는_가격은_거절한다() {
        byte[] body = "{\"name\":\"떡\",\"price\":9223372036854775808}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> MarketProductJson.parseCreate(JsonMapper.builder().build(), body))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_PRODUCT_REQUEST);
    }

    // 같은 가족의 다른 부모와 겹치지 않도록 가족 행을 잠근 뒤 센다.
    @Test
    void 판매_중_상품이_12개면_등록하지_않는다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.countByFamilyIdAndActiveTrue(5L)).thenReturn(12L);

        assertThatThrownBy(() -> marketService.create(1L, json("떡볶이", 500), JPEG, "image/jpeg"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MAX_ITEMS_EXCEEDED);
        InOrder order = inOrder(familyService, marketProductRepository);
        order.verify(familyService).lockFamily(5L);
        order.verify(marketProductRepository).countByFamilyIdAndActiveTrue(5L);
        verify(marketProductRepository, never()).save(any());
        verify(imageStorage, never()).store(any(), any(), any());
    }

    // 재활성화도 등록과 같은 가족 잠금을 상품 잠금보다 먼저 잡는다.
    @Test
    void 재활성화는_가족을_잠근_뒤_상한을_센다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(false, 500)));
        when(marketProductRepository.countByFamilyIdAndActiveTrue(5L)).thenReturn(12L);

        assertThatThrownBy(() -> marketService.update(1L, 301L, "{\"isActive\":true}".getBytes(StandardCharsets.UTF_8), null, null))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MAX_ITEMS_EXCEEDED);
        InOrder order = inOrder(familyService, marketProductRepository);
        order.verify(familyService).lockFamily(5L);
        order.verify(marketProductRepository).findByIdForUpdate(301L);
        order.verify(marketProductRepository).countByFamilyIdAndActiveTrue(5L);
    }

    // 새 상품 사진은 버전 키에 저장하고, 등록이 롤백되면 그 파일을 지운다.
    @Test
    void 등록이_롤백되면_저장한_사진을_지운다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.save(any(MarketProduct.class))).thenAnswer(invocation -> {
            MarketProduct product = invocation.getArgument(0);
            ReflectionTestUtils.setField(product, "id", 301L);
            return product;
        });

        var created = marketService.create(1L, json("떡볶이", 500), JPEG, "image/jpeg");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(imageStorage).store(key.capture(), eq(JPEG), eq("image/jpeg"));
        assertThat(key.getValue()).matches("market-items/301/[0-9a-f-]{36}");
        assertThat(created.imageUrl())
            .isEqualTo("/api/v1/images/market-items/301?v=" + key.getValue().substring("market-items/301/".length()));
        verify(imageStorage, never()).delete(any());

        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(imageStorage).delete(key.getValue());
    }

    // 기존 파일을 덮어쓰지 않고 새 키에 저장한다. 이전 파일은 커밋된 뒤에만 지운다.
    @Test
    void 사진을_바꾸면_새_키에_저장하고_이전_파일은_커밋_뒤에_지운다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        MarketProduct product = product(true, 500);
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product));

        var updated = marketService.update(1L, 301L, null, PNG, "image/png");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(imageStorage).store(key.capture(), eq(PNG), eq("image/png"));
        assertThat(key.getValue()).matches("market-items/301/[0-9a-f-]{36}").isNotEqualTo(OLD_ITEM_KEY);
        assertThat(updated.imageUrl()).isEqualTo(product.getImageUrl())
            .isEqualTo("/api/v1/images/market-items/301?v=" + key.getValue().substring("market-items/301/".length()));
        verify(marketProductRepository).saveAndFlush(product);
        verify(imageStorage, never()).delete(any());

        complete(TransactionSynchronization.STATUS_COMMITTED);

        verify(imageStorage).delete(OLD_ITEM_KEY);
        verify(imageStorage, never()).delete(key.getValue());
    }

    // 롤백되면 DB가 여전히 이전 키를 가리키므로 이전 파일은 두고 새 파일만 지운다.
    @Test
    void 사진_수정이_롤백되면_새_파일만_지운다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(true, 500)));

        marketService.update(1L, 301L, null, PNG, "image/png");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(imageStorage).store(key.capture(), eq(PNG), eq("image/png"));

        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(imageStorage).delete(key.getValue());
        verify(imageStorage, never()).delete(OLD_ITEM_KEY);
    }

    // 트랜잭션 밖에서는 롤백 정리를 걸 수 없으므로 파일을 만들기 전에 거절한다.
    @Test
    void 트랜잭션_밖에서는_사진을_저장하지_않는다() {
        TransactionSynchronizationManager.clearSynchronization();
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(true, 500)));

        assertThatThrownBy(() -> marketService.update(1L, 301L, null, PNG, "image/png"))
            .isInstanceOf(IllegalStateException.class);
        verify(imageStorage, never()).store(any(), any(), any());
    }

    // 조회는 DB에 커밋된 경로의 버전 키를 읽는다.
    @Test
    void 상품_사진은_DB가_가리키는_버전_키로_읽는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product(true, 500)));
        ImageStorage.StoredImage stored = new ImageStorage.StoredImage(JPEG, "image/jpeg");
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(stored);

        assertThat(marketService.loadItemImage(3L, 301L)).isSameAs(stored);
    }

    // 조회 중 이전 파일이 지워졌으면 커밋된 새 경로로 한 번 더 읽는다.
    @Test
    void 상품_사진이_교체되었으면_새_경로로_다시_읽는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        MarketProduct previous = product(true, 500);
        String newVersion = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
        MarketProduct updated = product(true, 500);
        updated.assignImageUrl("/api/v1/images/market-items/301?v=" + newVersion);
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(previous), Optional.of(updated));
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(null);
        ImageStorage.StoredImage stored = new ImageStorage.StoredImage(PNG, "image/png");
        when(imageStorage.load("market-items/301/" + newVersion)).thenReturn(stored);

        assertThat(marketService.loadItemImage(3L, 301L)).isSameAs(stored);
    }

    // 같은 영속성 컨텍스트의 상품은 findById가 이전 경로를 그대로 주므로 refresh로 다시 채운다.
    @Test
    void 같은_영속성_컨텍스트면_상품을_다시_채워_새_사진을_읽는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        MarketProduct product = product(true, 500);
        String newVersion = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product));
        when(entityManager.contains(product)).thenReturn(true);
        doAnswer(invocation -> {
            product.assignImageUrl("/api/v1/images/market-items/301?v=" + newVersion);
            return null;
        }).when(entityManager).refresh(product, LockModeType.PESSIMISTIC_READ);
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(null);
        ImageStorage.StoredImage stored = new ImageStorage.StoredImage(PNG, "image/png");
        when(imageStorage.load("market-items/301/" + newVersion)).thenReturn(stored);

        assertThat(marketService.loadItemImage(3L, 301L)).isSameAs(stored);
        verify(entityManager).refresh(product, LockModeType.PESSIMISTIC_READ);
        verify(marketProductRepository).findById(301L);
    }

    // 새 사진과 판매 중지가 함께 커밋되면, 다시 채운 행 기준으로 자녀에게는 새 사진을 주지 않는다.
    @Test
    void 다시_채운_상품이_판매_중지면_자녀의_사진_조회는_404이다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        MarketProduct product = product(true, 500);
        String newVersion = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product));
        when(entityManager.contains(product)).thenReturn(true);
        doAnswer(invocation -> {
            product.assignImageUrl("/api/v1/images/market-items/301?v=" + newVersion);
            product.changeActive(false);
            return null;
        }).when(entityManager).refresh(product, LockModeType.PESSIMISTIC_READ);
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(null);

        assertThatThrownBy(() -> marketService.loadItemImage(3L, 301L))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_NOT_FOUND);
        verify(imageStorage, never()).load("market-items/301/" + newVersion);
    }

    // 부모는 판매 중지 상품도 보므로 같은 경쟁 뒤에도 새 사진을 읽는다.
    @Test
    void 다시_채운_상품이_판매_중지여도_부모는_새_사진을_읽는다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        MarketProduct product = product(true, 500);
        String newVersion = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product));
        when(entityManager.contains(product)).thenReturn(true);
        doAnswer(invocation -> {
            product.assignImageUrl("/api/v1/images/market-items/301?v=" + newVersion);
            product.changeActive(false);
            return null;
        }).when(entityManager).refresh(product, LockModeType.PESSIMISTIC_READ);
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(null);
        ImageStorage.StoredImage stored = new ImageStorage.StoredImage(PNG, "image/png");
        when(imageStorage.load("market-items/301/" + newVersion)).thenReturn(stored);

        assertThat(marketService.loadItemImage(1L, 301L)).isSameAs(stored);
    }

    @Test
    void 상품_사진이_없으면_조회는_404이다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product(true, 500)));
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(null);

        assertThatThrownBy(() -> marketService.loadItemImage(3L, 301L))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_NOT_FOUND);
    }

    @Test
    void 자녀는_판매_중지_목록을_보지_못한다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));

        assertThatThrownBy(() -> marketService.list(3L, 0, 20, "false"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.FORBIDDEN);
    }

    // 멱등 기록 조회 전에 사용자 행을 잠그고, 스냅샷은 구매 전에 읽은 상품 사진을 새 주문 키에 그대로 쓴다.
    @Test
    void 같은_상품은_한_번만_사고_가격이_다르면_차감하지_않는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        MarketProduct product = product(true, 500);
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product));
        when(orderHistRepository.findByUserIdAndMarketProductIdForUpdate(3L, 301L))
            .thenReturn(List.of(), List.of(OrderHist.createMarketOrder(3L, 301L, "떡볶이", 500, null)));
        when(orderHistRepository.save(any(OrderHist.class))).thenAnswer(invocation -> {
            OrderHist order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 701L);
            return order;
        });
        when(pointService.spend(3L, 500, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 701L))
            .thenReturn(new PointLedgerEntry(9L, -500, 100, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 701L));
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(new ImageStorage.StoredImage(JPEG, "image/jpeg"));
        when(idempotencyService.execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), any(), any(), eq(MarketPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<MarketPurchaseResponse>>getArgument(5).get());

        var purchased = marketService.purchase(3L, 301L, 500L, KEY);

        assertThat(purchased.orderId()).isEqualTo(701L);
        assertThat(purchased.remainingPoints()).isEqualTo(100);
        assertThat(purchased.status()).isEqualTo("PENDING");
        ArgumentCaptor<String> snapshotKey = ArgumentCaptor.forClass(String.class);
        verify(imageStorage).store(snapshotKey.capture(), eq(JPEG), eq("image/jpeg"));
        // 구매 전 확인에서 읽은 사진을 다시 읽지 않는다.
        verify(imageStorage, times(1)).load(OLD_ITEM_KEY);
        verify(imageStorage, never()).copy(any(), any());
        assertThat(snapshotKey.getValue()).matches("market-orders/701/[0-9a-f-]{36}");
        assertThat(purchased.productImageUrl())
            .isEqualTo("/api/v1/images/market-orders/701?v=" + snapshotKey.getValue().substring("market-orders/701/".length()));
        InOrder order = inOrder(userService, idempotencyService);
        order.verify(userService).lockUser(3L);
        order.verify(idempotencyService).execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), eq(KEY), any(), any(), any());

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 500L, "22222222-2222-2222-2222-222222222222"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED);

        // 첫 구매에 쓰지 않은 새 키로 보내 저장된 응답이 아닌 가격 검사를 거친다.
        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 100L, "33333333-3333-3333-3333-333333333333"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.PRICE_CHANGED);
        verify(pointService).spend(any(), anyLong(), any(), any(), any());

        // 구매가 롤백되면 복사한 스냅샷 파일만 지운다.
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(imageStorage).delete(snapshotKey.getValue());
        verify(imageStorage, never()).delete(OLD_ITEM_KEY);
    }

    // 이미지 경로가 없거나 파일이 없으면 주문·차감 전에 거절한다.
    @Test
    void 이미지_경로가_없으면_구매하지_않는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        MarketProduct product = product(true, 500);
        product.assignImageUrl(null);
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product));
        when(orderHistRepository.findByUserIdAndMarketProductIdForUpdate(3L, 301L)).thenReturn(List.of());
        when(idempotencyService.execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), any(), any(), eq(MarketPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<MarketPurchaseResponse>>getArgument(5).get());

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 500L, KEY))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.ITEM_NOT_FOR_SALE);
        verify(orderHistRepository, never()).save(any());
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
        verify(imageStorage, never()).store(any(), any(), any());
    }

    @Test
    void 이미지_파일이_없으면_구매하지_않는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(true, 500)));
        when(orderHistRepository.findByUserIdAndMarketProductIdForUpdate(3L, 301L)).thenReturn(List.of());
        when(imageStorage.load(OLD_ITEM_KEY)).thenReturn(null);
        when(idempotencyService.execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), any(), any(), eq(MarketPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<MarketPurchaseResponse>>getArgument(5).get());

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 500L, KEY))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.ITEM_NOT_FOR_SALE);
        verify(orderHistRepository, never()).save(any());
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
        verify(imageStorage, never()).store(any(), any(), any());
    }

    // 이미 산 뒤 부모가 판매 중지한 상품을 새 키로 다시 사면 판매 중지가 아니라 중복 구매로 거절한다.
    @Test
    void 이미_산_상품이_판매_중지되면_새_키의_재구매는_중복_구매이다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(false, 500)));
        when(orderHistRepository.findByUserIdAndMarketProductIdForUpdate(3L, 301L))
            .thenReturn(List.of(OrderHist.createMarketOrder(3L, 301L, "떡볶이", 500, null)));
        when(idempotencyService.execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), any(), any(), eq(MarketPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<MarketPurchaseResponse>>getArgument(5).get());

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 500L, "22222222-2222-2222-2222-222222222222"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED);
        verify(orderHistRepository, never()).save(any());
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
        verify(imageStorage, never()).load(any());
    }

    // 사지 않은 판매 중지 상품은 그대로 판매 중지로 거절한다.
    @Test
    void 사지_않은_판매_중지_상품은_구매하지_않는다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));
        when(userService.lockUser(3L)).thenReturn(User.create("차카"));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(false, 500)));
        when(orderHistRepository.findByUserIdAndMarketProductIdForUpdate(3L, 301L)).thenReturn(List.of());
        when(idempotencyService.execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), any(), any(), eq(MarketPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<MarketPurchaseResponse>>getArgument(5).get());

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 500L, KEY))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.ITEM_NOT_FOR_SALE);
        verify(pointService, never()).spend(any(), anyLong(), any(), any(), any());
    }

    // 같은 가족의 다른 부모가 다시 지급해도 처음 처리자와 시각을 유지한다. 시각은 DATETIME(6)에 맞춰 마이크로초까지 남긴다.
    @Test
    void 이미_지급한_주문은_처리자를_바꾸지_않는다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(familyService.getFamilyMemberByUserId(2L)).thenReturn(FamilyMember.create(5L, 2L, FamilyRole.PARENT));
        OrderHist order = OrderHist.createMarketOrder(3L, 301L, "떡볶이", 500, "멋져");
        ReflectionTestUtils.setField(order, "id", 701L);
        when(orderHistRepository.findByIdForUpdate(701L)).thenReturn(Optional.of(order));
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product(true, 500)));
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        try {
            var first = marketService.fulfill(1L, 701L);
            var second = marketService.fulfill(2L, 701L);

            assertThat(first.status()).isEqualTo("FULFILLED");
            assertThat(first.fulfilledBy()).isEqualTo(1L);
            assertThat(second.status()).isEqualTo("FULFILLED");
            assertThat(second.fulfilledAt()).isEqualTo(first.fulfilledAt());
            assertThat(second.fulfilledBy()).isEqualTo(1L);
            assertThat(order.getFulfilledBy()).isEqualTo(1L);
            assertThat(order.getFulfilledAt().getNano() % 1_000).isZero();
            assertThat(order.getStatus()).isEqualTo(OrderStatus.FULFILLED);
            assertThat(order.getFulfilledAt()).isCloseTo(LocalDateTime.now(ZoneOffset.UTC), within(5, ChronoUnit.SECONDS));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void 이미_중지된_상품은_다시_중지할_수_없다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.findByIdForUpdate(301L)).thenReturn(Optional.of(product(false, 500)));

        assertThatThrownBy(() -> marketService.deactivate(1L, 301L))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_NOT_FOUND);
    }

    /** 트랜잭션 매니저가 커밋·롤백 뒤에 하는 동기화 호출을 흉내 낸다. */
    private static void complete(int status) {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        if (status == TransactionSynchronization.STATUS_COMMITTED) {
            synchronizations.forEach(TransactionSynchronization::afterCommit);
        }
        synchronizations.forEach(synchronization -> synchronization.afterCompletion(status));
    }

    private static byte[] json(String name, int price) {
        return ("{\"name\":\"" + name + "\",\"price\":" + price + "}").getBytes(StandardCharsets.UTF_8);
    }

    private static MarketProduct product(boolean active, long price) {
        MarketProduct product = MarketProduct.create(5L, 1L, "떡볶이", "설명", price, "멋져");
        ReflectionTestUtils.setField(product, "id", 301L);
        ReflectionTestUtils.setField(product, "active", active);
        product.assignImageUrl("/api/v1/images/market-items/301?v=" + OLD_VERSION);
        return product;
    }
}
