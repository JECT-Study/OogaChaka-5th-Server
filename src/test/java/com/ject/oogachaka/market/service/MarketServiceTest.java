package com.ject.oogachaka.market.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** 상품 상한, 1회 구매, 가격 불일치, 지급 완료의 멱등을 검증한다. 저장소와 포인트는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class MarketServiceTest {

    private static final String KEY = "11111111-1111-1111-1111-111111111111";
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};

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

    private MarketService marketService;

    @BeforeEach
    void setUp() {
        marketService = new MarketService(marketProductRepository, orderHistRepository, familyMemberRepository, familyService,
            userService, pointService, idempotencyService, imageStorage, JsonMapper.builder().build());
    }

    @Test
    void long_범위를_넘는_가격은_거절한다() {
        byte[] body = "{\"name\":\"떡\",\"price\":9223372036854775808}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> MarketProductJson.parseCreate(JsonMapper.builder().build(), body))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_PRODUCT_REQUEST);
    }

    @Test
    void 판매_중_상품이_12개면_등록하지_않는다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(userService.lockUser(1L)).thenReturn(User.create("부모"));
        when(marketProductRepository.countByFamilyIdAndActiveTrue(5L)).thenReturn(12L);

        assertThatThrownBy(() -> marketService.create(1L, json("떡볶이", 500), JPEG, "image/jpeg"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MAX_ITEMS_EXCEEDED);
        verify(marketProductRepository, never()).save(any());
    }

    @Test
    void 자녀는_판매_중지_목록을_보지_못한다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(5L, 3L, FamilyRole.CHILD));

        assertThatThrownBy(() -> marketService.list(3L, 0, 20, "false"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.FORBIDDEN);
    }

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
        when(idempotencyService.execute(eq(3L), eq(MarketService.PURCHASE_SCOPE), any(), any(), eq(MarketPurchaseResponse.class), any()))
            .thenAnswer(invocation -> invocation.<Supplier<MarketPurchaseResponse>>getArgument(5).get());

        var purchased = marketService.purchase(3L, 301L, 500L, KEY);

        assertThat(purchased.orderId()).isEqualTo(701L);
        assertThat(purchased.remainingPoints()).isEqualTo(100);
        assertThat(purchased.productImageUrl()).isEqualTo("/api/v1/images/market-orders/701");
        assertThat(purchased.status()).isEqualTo("PENDING");
        verify(imageStorage).copy("market-items/301", "market-orders/701");

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 500L, "22222222-2222-2222-2222-222222222222"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED);

        assertThatThrownBy(() -> marketService.purchase(3L, 301L, 100L, KEY))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.PRICE_CHANGED);
        verify(pointService).spend(any(), anyLong(), any(), any(), any());
    }

    @Test
    void 이미_지급한_주문은_처리자를_바꾸지_않는다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        OrderHist order = OrderHist.createMarketOrder(3L, 301L, "떡볶이", 500, "멋져");
        ReflectionTestUtils.setField(order, "id", 701L);
        when(orderHistRepository.findByIdForUpdate(701L)).thenReturn(Optional.of(order));
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product(true, 500)));
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        try {
            var first = marketService.fulfill(1L, 701L);
            var second = marketService.fulfill(1L, 701L);

            assertThat(first.status()).isEqualTo("FULFILLED");
            assertThat(second.fulfilledAt()).isEqualTo(first.fulfilledAt());
            assertThat(second.fulfilledBy()).isEqualTo(1L);
            assertThat(order.getStatus()).isEqualTo(OrderStatus.FULFILLED);
            assertThat(order.getFulfilledAt()).isCloseTo(LocalDateTime.now(ZoneOffset.UTC), within(5, ChronoUnit.SECONDS));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void 이미_중지된_상품은_다시_중지할_수_없다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(5L, 1L, FamilyRole.PARENT));
        when(marketProductRepository.findById(301L)).thenReturn(Optional.of(product(false, 500)));

        assertThatThrownBy(() -> marketService.deactivate(1L, 301L))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.MARKET_ITEM_NOT_FOUND);
    }

    private static byte[] json(String name, int price) {
        return ("{\"name\":\"" + name + "\",\"price\":" + price + "}").getBytes(StandardCharsets.UTF_8);
    }

    private static MarketProduct product(boolean active, long price) {
        MarketProduct product = MarketProduct.create(5L, 1L, "떡볶이", "설명", price, "멋져");
        ReflectionTestUtils.setField(product, "id", 301L);
        ReflectionTestUtils.setField(product, "active", active);
        product.assignImageUrl("/api/v1/images/market-items/301");
        return product;
    }
}
