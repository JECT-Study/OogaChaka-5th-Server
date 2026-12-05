package com.ject.oogachaka.market.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.idempotency.IdempotencyService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.market.dto.MarketItemResponse;
import com.ject.oogachaka.market.dto.MarketPurchaseResponse;
import com.ject.oogachaka.market.entity.MarketProduct;
import com.ject.oogachaka.market.repository.MarketProductRepository;
import com.ject.oogachaka.market.repository.OrderHistRepository;
import com.ject.oogachaka.market.storage.ImageStorage.StoredImage;
import com.ject.oogachaka.market.storage.LocalImageStorage;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실제 MySQL(기본 REPEATABLE READ, 등록·수정·구매는 READ COMMITTED)과 로컬 파일 저장소에서 상품 상한의 가족 잠금,
 * 이미지 버전 키, 트랜잭션 완료에 따른 파일 정리, 서로 다른 가족·사용자의 동시 쓰기에서 데드락이 없는지를 검증한다.
 * 이미지 디렉터리는 테스트 클래스마다 새 임시 디렉터리이며, LocalImageStorage는 운영처럼 설정 문자열 생성자로 만든다.
 */
@Import({
    MarketService.class, IdempotencyService.class, LocalImageStorage.class,
    MarketServiceIntegrationTest.JsonTestConfig.class
})
class MarketServiceIntegrationTest extends MySqlIntegrationTest {

    // 스레드가 우연히 순서대로 실행된 라운드가 있어도 경쟁이 일어난 라운드를 충분히 포함하도록 반복한다.
    private static final int ROUNDS = 5;
    private static final int PURCHASE_ROUNDS = 10;
    private static final int BUYERS = 4;
    private static final long TIMEOUT_SECONDS = 30;
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 2};
    private static final byte[] INACTIVE = "{\"isActive\":false}".getBytes(StandardCharsets.UTF_8);

    @TempDir
    static Path imageDirectory;

    @Autowired
    private MarketService marketService;

    @Autowired
    private MarketProductRepository marketProductRepository;

    @Autowired
    private OrderHistRepository orderHistRepository;

    // 구매 트랜잭션 안에서 실제 연결의 격리 수준을 읽으려고 감싼다. 동작은 실제 메서드 그대로다.
    @MockitoSpyBean
    private IdempotencyService idempotencyService;

    // 등록·재활성화 트랜잭션 안에서 실제 연결의 격리 수준을 읽으려고 감싼다. 동작은 실제 메서드 그대로다.
    @MockitoSpyBean
    private FamilyService familyService;

    @PersistenceContext
    private EntityManager entityManager;

    private ExecutorService executor;

    @TestConfiguration(proxyBeanMethods = false)
    static class JsonTestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }
    }

    @DynamicPropertySource
    static void imageDirectory(DynamicPropertyRegistry registry) {
        registry.add("app.market.image-dir", () -> imageDirectory.toString());
    }

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(BUYERS * 2);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    // 판매 중 11개에서 같은 가족의 부모 두 명이 동시에 등록하면 가족 잠금으로 직렬화되어 하나만 성공한다.
    @Test
    void 다른_부모가_동시에_등록해도_판매_중_상품은_12개를_넘지_않는다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyFixture family = saveFamily(11, 0);

            List<Outcome> outcomes = runConcurrently(
                () -> marketService.create(family.firstParentId(), json("첫째 부모 상품"), JPEG, "image/jpeg"),
                () -> marketService.create(family.secondParentId(), json("둘째 부모 상품"), JPEG, "image/jpeg"));

            assertOneSucceededAndOneExceeded(outcomes, round);
            assertThat(activeCount(family.familyId())).as("round %d", round).isEqualTo(12);
        }
    }

    // 등록과 재활성화는 같은 가족 잠금을 쓰므로 둘이 겹쳐도 하나만 성공한다.
    @Test
    void 등록과_재활성화가_겹쳐도_판매_중_상품은_12개를_넘지_않는다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            FamilyFixture family = saveFamily(11, 1);
            Long inactiveId = family.inactiveProductIds().get(0);

            List<Outcome> outcomes = runConcurrently(
                () -> marketService.create(family.firstParentId(), json("새 상품"), JPEG, "image/jpeg"),
                () -> marketService.update(family.secondParentId(), inactiveId,
                    "{\"isActive\":true}".getBytes(StandardCharsets.UTF_8), null, null));

            assertOneSucceededAndOneExceeded(outcomes, round);
            assertThat(activeCount(family.familyId())).as("round %d", round).isEqualTo(12);
        }
    }

    // 수정이 커밋되기 전에도, 롤백된 뒤에도 기존 사진이 그대로 보이고 이번 요청이 만든 파일은 지워진다.
    @Test
    void 사진_수정이_롤백되면_기존_사진을_그대로_보여주고_새_파일을_지운다() {
        FamilyFixture family = saveFamily(0, 0);
        MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
        Long itemId = created.itemId();
        List<String> originalFiles = files("market-items/" + itemId);
        assertThat(originalFiles).hasSize(1);

        newTransaction().executeWithoutResult(status -> {
            MarketItemResponse updated = marketService.update(family.firstParentId(), itemId, null, PNG, "image/png");
            assertThat(updated.imageUrl()).isNotEqualTo(created.imageUrl());
            assertThat(files("market-items/" + itemId)).hasSize(2).containsAll(originalFiles);

            StoredImage duringUpdate = runInOtherTransaction(() -> marketService.loadItemImage(family.childId(), itemId));
            assertThat(duringUpdate.content()).containsExactly(JPEG);
            assertThat(duringUpdate.contentType()).isEqualTo("image/jpeg");
            status.setRollbackOnly();
        });

        StoredImage afterRollback = marketService.loadItemImage(family.childId(), itemId);
        assertThat(afterRollback.content()).containsExactly(JPEG);
        assertThat(afterRollback.contentType()).isEqualTo("image/jpeg");
        assertThat(marketService.get(family.childId(), itemId).imageUrl()).isEqualTo(created.imageUrl());
        assertThat(files("market-items/" + itemId)).containsExactlyElementsOf(originalFiles);
    }

    // 새 경로가 커밋된 뒤에야 이전 파일을 지우고, 이후 조회는 새 사진과 MIME을 함께 돌려준다.
    @Test
    void 사진_수정이_커밋되면_이전_파일을_지운다() {
        FamilyFixture family = saveFamily(0, 0);
        MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
        Long itemId = created.itemId();
        List<String> originalFiles = files("market-items/" + itemId);

        MarketItemResponse updated = marketService.update(family.firstParentId(), itemId, null, PNG, "image/png");

        assertThat(updated.imageUrl()).isNotEqualTo(created.imageUrl());
        assertThat(marketService.get(family.childId(), itemId).imageUrl()).isEqualTo(updated.imageUrl());
        StoredImage image = marketService.loadItemImage(family.childId(), itemId);
        assertThat(image.content()).containsExactly(PNG);
        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(files("market-items/" + itemId)).hasSize(1).doesNotContainAnyElementsOf(originalFiles);
    }

    // 같은 트랜잭션에서 이미 읽은 상품은 다른 트랜잭션이 사진을 바꿔도 컨텍스트에 이전 경로가 남는다.
    // 파일이 없으면 잠금 조회로 다시 채워 새 사진을 보여준다.
    @Test
    void 같은_트랜잭션에서_사진이_교체되면_새_사진을_보여준다() {
        FamilyFixture family = saveFamily(0, 0);
        MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
        Long itemId = created.itemId();

        StoredImage image = newTransaction().execute(status -> {
            assertThat(marketService.get(family.childId(), itemId).imageUrl()).isEqualTo(created.imageUrl());
            runInOtherTransaction(() -> marketService.update(family.firstParentId(), itemId, null, PNG, "image/png"));
            return marketService.loadItemImage(family.childId(), itemId);
        });

        assertThat(image.content()).containsExactly(PNG);
        assertThat(image.contentType()).isEqualTo("image/png");
    }

    // 자녀가 판매 중 상품을 읽은 뒤 부모가 새 사진과 판매 중지를 함께 커밋하면, 이전 파일이 지워져 다시 채운 행은 판매 중지다.
    // 자녀는 한 번도 공개되지 않은 새 사진을 받지 않고 404를 받는다.
    @Test
    void 같은_트랜잭션에서_사진_교체와_판매_중지가_커밋되면_자녀에게는_404이다() {
        FamilyFixture family = saveFamily(0, 0);
        MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
        Long itemId = created.itemId();
        List<String> originalFiles = files("market-items/" + itemId);

        Throwable thrown = newTransaction().execute(status -> {
            assertThat(marketService.get(family.childId(), itemId).isActive()).isTrue();
            runInOtherTransaction(() -> marketService.update(family.firstParentId(), itemId, INACTIVE, PNG, "image/png"));
            assertThat(files("market-items/" + itemId)).hasSize(1).doesNotContainAnyElementsOf(originalFiles);
            Throwable error = catchThrowable(() -> marketService.loadItemImage(family.childId(), itemId));
            // 서비스 예외가 참여한 트랜잭션을 롤백 전용으로 표시했으므로 바깥 트랜잭션도 롤백으로 끝낸다.
            status.setRollbackOnly();
            return error;
        });

        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MARKET_ITEM_NOT_FOUND));
    }

    // 부모는 판매 중지 상품도 보므로 같은 경쟁 뒤에도 다시 채운 경로로 새 사진을 받는다.
    @Test
    void 같은_트랜잭션에서_사진_교체와_판매_중지가_커밋되어도_부모는_새_사진을_본다() {
        FamilyFixture family = saveFamily(0, 0);
        MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
        Long itemId = created.itemId();

        StoredImage image = newTransaction().execute(status -> {
            assertThat(marketService.get(family.secondParentId(), itemId).isActive()).isTrue();
            runInOtherTransaction(() -> marketService.update(family.firstParentId(), itemId, INACTIVE, PNG, "image/png"));
            return marketService.loadItemImage(family.secondParentId(), itemId);
        });

        assertThat(image.content()).containsExactly(PNG);
        assertThat(image.contentType()).isEqualTo("image/png");
    }

    // 사진 API는 클래스 기본값인 읽기 전용 트랜잭션(REQUIRED, 기본 격리 수준)에서 돈다.
    // 읽기 전용 트랜잭션에서도 이전 파일이 지워진 뒤 잠금 조회로 다시 채워 새 사진을 보여주는지 확인한다.
    @Test
    void 읽기_전용_트랜잭션에서_사진이_교체되면_새_사진을_보여준다() {
        FamilyFixture family = saveFamily(0, 0);
        MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
        Long itemId = created.itemId();
        List<String> originalFiles = files("market-items/" + itemId);
        TransactionTemplate readOnly = newTransaction();
        readOnly.setReadOnly(true);
        readOnly.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        StoredImage image = readOnly.execute(status -> {
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            // 스프링 표시만이 아니라 MySQL 세션도 READ ONLY 트랜잭션이어야 잠금 조회 허용 여부까지 검증된다.
            assertThat(((Number) entityManager.createNativeQuery("SELECT @@transaction_read_only")
                .getSingleResult()).intValue()).isEqualTo(1);
            assertThat(marketService.get(family.childId(), itemId).imageUrl()).isEqualTo(created.imageUrl());
            MarketItemResponse updated = runInOtherTransaction(
                () -> marketService.update(family.firstParentId(), itemId, null, PNG, "image/png"));
            // 커밋 뒤 이전 파일은 지워졌지만 이 트랜잭션의 영속성 컨텍스트는 아직 이전 경로를 들고 있다.
            assertThat(files("market-items/" + itemId)).hasSize(1).doesNotContainAnyElementsOf(originalFiles);
            assertThat(updated.imageUrl()).isNotEqualTo(created.imageUrl());
            assertThat(marketService.get(family.childId(), itemId).imageUrl()).isEqualTo(created.imageUrl());
            return marketService.loadItemImage(family.childId(), itemId);
        });

        assertThat(image.content()).containsExactly(PNG);
        assertThat(image.contentType()).isEqualTo("image/png");
    }

    // 등록이 롤백되면 상품 행과 함께 이번 요청이 저장한 사진 파일도 남지 않는다.
    @Test
    void 등록이_롤백되면_저장한_사진을_지운다() {
        FamilyFixture family = saveFamily(0, 0);

        Long itemId = newTransaction().execute(status -> {
            MarketItemResponse created = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg");
            assertThat(files("market-items/" + created.itemId())).hasSize(1);
            status.setRollbackOnly();
            return created.itemId();
        });

        assertThat(marketProductRepository.findById(itemId)).isEmpty();
        assertThat(files("market-items/" + itemId)).isEmpty();
    }

    // 구매가 롤백되면 주문 스냅샷 파일을 지우고, 커밋된 상품 사진은 그대로 둔다.
    @Test
    void 구매가_롤백되면_스냅샷_파일을_지운다() {
        FamilyFixture family = saveFamily(0, 0);
        Long itemId = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId();
        List<String> itemFiles = files("market-items/" + itemId);

        Long orderId = newTransaction().execute(status -> {
            MarketPurchaseResponse purchased = marketService.purchase(family.childId(), itemId, 500L,
                "33333333-3333-3333-3333-333333333333");
            assertThat(files("market-orders/" + purchased.orderId())).hasSize(1);
            status.setRollbackOnly();
            return purchased.orderId();
        });

        assertThat(orderHistRepository.findById(orderId)).isEmpty();
        assertThat(files("market-orders/" + orderId)).isEmpty();
        assertThat(files("market-items/" + itemId)).containsExactlyElementsOf(itemFiles);
        assertThat(committedPoint(family.childId())).isEqualTo(1_000);
    }

    // 같은 멱등 키의 동시 재요청은 사용자 잠금 뒤 잠금 조회로 앞선 기록을 보고 같은 응답을 받는다.
    @Test
    void 같은_멱등_키로_동시에_구매하면_같은_주문을_돌려준다() throws Exception {
        FamilyFixture family = saveFamily(0, 0);
        Long itemId = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId();
        String key = "44444444-4444-4444-4444-444444444444";

        List<Outcome> outcomes = runConcurrently(
            () -> marketService.purchase(family.childId(), itemId, 500L, key),
            () -> marketService.purchase(family.childId(), itemId, 500L, key));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        // 뒤의 요청은 저장된 응답을 받으므로 주문 번호뿐 아니라 응답 전체가 같아야 한다.
        assertThat(outcomes).extracting(outcome -> (MarketPurchaseResponse) outcome.result())
            .containsOnly((MarketPurchaseResponse) outcomes.get(0).result());
        assertThat(committedPoint(family.childId())).isEqualTo(500);
        StoredImage snapshot = marketService.loadOrderImage(family.childId(),
            ((MarketPurchaseResponse) outcomes.get(0).result()).orderId());
        assertThat(snapshot.content()).containsExactly(JPEG);
    }

    // 산 뒤 판매 중지된 상품을 새 키로 다시 사면 중복 구매(409)이고 포인트는 그대로다.
    @Test
    void 이미_산_상품이_판매_중지되면_새_키의_재구매는_중복_구매이다() {
        FamilyFixture family = saveFamily(0, 0);
        Long itemId = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId();
        marketService.purchase(family.childId(), itemId, 500L, "55555555-5555-5555-5555-555555555555");
        marketService.deactivate(family.firstParentId(), itemId);

        Throwable error = catchThrowable(() -> marketService.purchase(family.childId(), itemId, 500L,
            "66666666-6666-6666-6666-666666666666"));

        assertThat(error).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) error).getErrorCode()).isEqualTo(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED);
        assertThat(committedPoint(family.childId())).isEqualTo(500);
    }

    // 지급 응답의 시각은 DATETIME(6)에서 다시 읽은 값과 같다.
    @Test
    void 지급_응답의_시각은_다시_조회한_값과_같다() {
        FamilyFixture family = saveFamily(0, 0);
        Long itemId = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId();
        Long orderId = marketService.purchase(family.childId(), itemId, 500L,
            "77777777-7777-7777-7777-777777777777").orderId();

        var fulfilled = marketService.fulfill(family.firstParentId(), orderId);

        var listed = marketService.listOrders(family.firstParentId(), null, null, "FULFILLED").items();
        assertThat(listed).singleElement()
            .satisfies(order -> assertThat(order.fulfilledAt()).isEqualTo(fulfilled.fulfilledAt()));
    }

    /*
     * 서로 다른 자녀가 동시에 각자 다른 상품을 사도 데드락 없이 모두 성공한다.
     * REPEATABLE READ에서 없는 멱등 키·주문을 잠금 조회하면 같은 간격(gap)에 잠금이 겹쳐 INSERT끼리 데드락이 났다.
     */
    @Test
    void 다른_자녀들이_동시에_다른_상품을_사도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            BuyersFixture fixture = saveBuyers(BUYERS);
            List<Callable<?>> purchases = new ArrayList<>();
            for (int index = 0; index < BUYERS; index++) {
                Long childId = fixture.childIds().get(index);
                Long itemId = fixture.itemIds().get(index);
                purchases.add(() -> marketService.purchase(childId, itemId, 500L, UUID.randomUUID().toString()));
            }

            List<Outcome> outcomes = runConcurrently(purchases);

            assertAllPurchased(fixture, outcomes, round);
            for (int index = 0; index < BUYERS; index++) {
                assertThat(orderedItems(fixture.childIds().get(index))).as("round %d", round)
                    .containsExactly(fixture.itemIds().get(index));
            }
        }
    }

    // 서로 다른 자녀가 동시에 같은 상품을 사도 상품 잠금으로 차례로 처리되어 데드락 없이 모두 성공한다.
    @Test
    void 다른_자녀들이_동시에_같은_상품을_사도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            BuyersFixture fixture = saveBuyers(BUYERS);
            Long itemId = fixture.itemIds().get(0);
            List<Callable<?>> purchases = new ArrayList<>();
            for (Long childId : fixture.childIds()) {
                purchases.add(() -> marketService.purchase(childId, itemId, 500L, UUID.randomUUID().toString()));
            }

            List<Outcome> outcomes = runConcurrently(purchases);

            assertAllPurchased(fixture, outcomes, round);
            for (Long childId : fixture.childIds()) {
                assertThat(orderedItems(childId)).as("round %d", round).containsExactly(itemId);
            }
        }
    }

    // 바깥 트랜잭션 없이 호출한 등록·수정은 실제 MySQL 연결에서 READ COMMITTED로 실행된다.
    @Test
    void 등록과_수정은_READ_COMMITTED_트랜잭션으로_실행한다() {
        FamilyFixture family = saveFamily(0, 0);
        List<Object> isolations = new ArrayList<>();
        doAnswer(invocation -> {
            isolations.add(entityManager.createNativeQuery("select @@transaction_isolation").getSingleResult());
            return invocation.callRealMethod();
        }).when(familyService).lockFamily(any());

        Long itemId = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId();
        marketService.deactivate(family.firstParentId(), itemId);
        marketService.update(family.firstParentId(), itemId, "{\"isActive\":true}".getBytes(StandardCharsets.UTF_8), null, null);

        assertThat(isolations).containsExactly("READ-COMMITTED", "READ-COMMITTED");
    }

    // 바깥 트랜잭션 없이 호출한 구매는 실제 MySQL 연결에서 READ COMMITTED로 실행된다(HibernateJpaDialect가 연결에 적용).
    @Test
    void 구매는_READ_COMMITTED_트랜잭션으로_실행한다() {
        BuyersFixture fixture = saveBuyers(1);
        AtomicReference<Object> isolation = new AtomicReference<>();
        doAnswer(invocation -> {
            isolation.set(entityManager.createNativeQuery("select @@transaction_isolation").getSingleResult());
            return invocation.callRealMethod();
        }).when(idempotencyService).execute(any(), any(), any(), any(), any(), any());

        marketService.purchase(fixture.childIds().get(0), fixture.itemIds().get(0), 500L, UUID.randomUUID().toString());

        assertThat(isolation.get()).isEqualTo("READ-COMMITTED");
    }

    // 같은 자녀가 다른 키로 같은 상품을 동시에 다시 사면 한 건만 성공하고 나머지는 중복 구매다.
    @Test
    void 같은_자녀가_다른_키로_동시에_사면_한_번만_산다() throws Exception {
        BuyersFixture fixture = saveBuyers(1);
        Long childId = fixture.childIds().get(0);
        Long itemId = fixture.itemIds().get(0);

        List<Outcome> outcomes = runConcurrently(List.of(
            () -> marketService.purchase(childId, itemId, 500L, UUID.randomUUID().toString()),
            () -> marketService.purchase(childId, itemId, 500L, UUID.randomUUID().toString())));

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded()).singleElement()
            .satisfies(outcome -> assertThat(outcome.error()).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MARKET_ITEM_ALREADY_PURCHASED)));
        assertThat(committedPoint(childId)).isEqualTo(500);
        assertThat(orderedItems(childId)).containsExactly(itemId);
    }

    /*
     * 서로 다른 가족의 부모가 동시에 첫 상품을 등록해도 데드락 없이 모두 성공한다.
     * REPEATABLE READ에서 판매 중 상품 수를 잠금 조회하면 가족 인덱스의 간격까지 잠겨, 상품이 없는 가족끼리 INSERT가 데드락을 냈다.
     */
    @Test
    void 다른_가족들이_동시에_등록해도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            List<FamilyFixture> families = saveFamilies(0, 0);
            List<Callable<?>> creates = new ArrayList<>();
            for (FamilyFixture family : families) {
                creates.add(() -> marketService.create(family.firstParentId(), json("새 상품"), JPEG, "image/jpeg"));
            }

            assertAllSucceeded(runConcurrently(creates), round);
            for (FamilyFixture family : families) {
                assertThat(activeCount(family.familyId())).as("round %d", round).isEqualTo(1);
            }
        }
    }

    // 서로 다른 가족이 동시에 12번째 상품을 다시 판매해도 데드락 없이 모두 성공한다.
    @Test
    void 다른_가족들이_동시에_재활성화해도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            List<FamilyFixture> families = saveFamilies(11, 1);
            List<Callable<?>> updates = new ArrayList<>();
            for (FamilyFixture family : families) {
                updates.add(() -> marketService.update(family.secondParentId(), family.inactiveProductIds().get(0),
                    "{\"isActive\":true}".getBytes(StandardCharsets.UTF_8), null, null));
            }

            assertAllSucceeded(runConcurrently(updates), round);
            for (FamilyFixture family : families) {
                assertThat(activeCount(family.familyId())).as("round %d", round).isEqualTo(12);
            }
        }
    }

    // 서로 다른 가족이 동시에 이름과 사진을 바꿔도 데드락 없이 모두 성공하고 새 사진이 보인다.
    @Test
    void 다른_가족들이_동시에_이름과_사진을_바꿔도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            List<FamilyFixture> families = saveFamilies(0, 0);
            List<Long> itemIds = createItems(families);
            List<Callable<?>> updates = new ArrayList<>();
            for (int index = 0; index < families.size(); index++) {
                Long parentId = families.get(index).firstParentId();
                Long itemId = itemIds.get(index);
                updates.add(() -> marketService.update(parentId, itemId,
                    "{\"name\":\"바뀐 상품\"}".getBytes(StandardCharsets.UTF_8), PNG, "image/png"));
            }

            assertAllSucceeded(runConcurrently(updates), round);
            for (int index = 0; index < families.size(); index++) {
                Long childId = families.get(index).childId();
                assertThat(marketService.get(childId, itemIds.get(index)).name()).isEqualTo("바뀐 상품");
                assertThat(marketService.loadItemImage(childId, itemIds.get(index)).contentType()).isEqualTo("image/png");
            }
        }
    }

    // 서로 다른 가족이 동시에 판매 중지해도 데드락 없이 모두 성공한다.
    @Test
    void 다른_가족들이_동시에_판매_중지해도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            List<FamilyFixture> families = saveFamilies(0, 0);
            List<Long> itemIds = createItems(families);
            List<Callable<?>> deactivations = new ArrayList<>();
            for (int index = 0; index < families.size(); index++) {
                Long parentId = families.get(index).firstParentId();
                Long itemId = itemIds.get(index);
                deactivations.add(() -> {
                    marketService.deactivate(parentId, itemId);
                    return null;
                });
            }

            assertAllSucceeded(runConcurrently(deactivations), round);
            for (FamilyFixture family : families) {
                assertThat(activeCount(family.familyId())).as("round %d", round).isZero();
            }
        }
    }

    // 서로 다른 가족이 동시에 지급 완료해도 데드락 없이 모두 성공한다.
    @Test
    void 다른_가족들이_동시에_지급해도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            List<FamilyFixture> families = saveFamilies(0, 0);
            List<Long> orderIds = purchaseItems(families, createItems(families));
            List<Callable<?>> fulfills = new ArrayList<>();
            for (int index = 0; index < families.size(); index++) {
                Long parentId = families.get(index).secondParentId();
                Long orderId = orderIds.get(index);
                fulfills.add(() -> marketService.fulfill(parentId, orderId));
            }

            assertAllSucceeded(runConcurrently(fulfills), round);
            for (Long orderId : orderIds) {
                assertThat(orderHistRepository.findById(orderId).orElseThrow().getFulfilledBy()).isNotNull();
            }
        }
    }

    // 서로 다른 가족이 등록·재활성화·사진 수정·판매 중지·구매·지급을 한꺼번에 해도 데드락 없이 모두 성공한다.
    @Test
    void 다른_가족들의_여러_쓰기가_겹쳐도_모두_성공한다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            List<FamilyFixture> families = saveFamilies(11, 1);
            List<Long> itemIds = createItemsWithoutLimit(families);
            List<Long> orderIds = purchaseItems(families, itemIds);
            FamilyFixture creating = families.get(0);
            FamilyFixture reactivating = families.get(1);
            FamilyFixture updating = families.get(2);
            FamilyFixture fulfilling = families.get(3);
            BuyersFixture buyers = saveBuyers(1);
            Long deactivatingItemId = marketProductRepository
                .findByFamilyIdAndActive(fulfilling.familyId(), true, Pageable.unpaged()).getContent().stream()
                .filter(product -> product.getImageUrl() == null).findFirst().orElseThrow().getId();

            List<Outcome> outcomes = runConcurrently(List.of(
                () -> marketService.create(creating.secondParentId(), json("새 상품"), JPEG, "image/jpeg"),
                () -> marketService.update(reactivating.secondParentId(), reactivating.inactiveProductIds().get(0),
                    "{\"isActive\":true}".getBytes(StandardCharsets.UTF_8), null, null),
                () -> marketService.update(updating.firstParentId(), itemIds.get(2), null, PNG, "image/png"),
                () -> {
                    marketService.deactivate(fulfilling.secondParentId(), deactivatingItemId);
                    return null;
                },
                () -> marketService.fulfill(fulfilling.firstParentId(), orderIds.get(3)),
                () -> marketService.purchase(buyers.childIds().get(0), buyers.itemIds().get(0), 500L,
                    UUID.randomUUID().toString())));

            assertAllSucceeded(outcomes, round);
            assertThat(activeCount(creating.familyId())).as("round %d", round).isEqualTo(12);
            assertThat(activeCount(reactivating.familyId())).as("round %d", round).isEqualTo(12);
        }
    }

    /*
     * 같은 상품의 사진 수정과 판매 중지가 겹쳐도 판매 중지가 수정 전 행으로 덮어쓰지 않는다.
     * 판매 중지가 상품을 잠금 없이 읽으면 사진 경로가 이전 값으로 돌아가고, 커밋 뒤 지운 이전 파일을 가리켰다.
     */
    @Test
    void 같은_상품의_사진_수정과_판매_중지가_겹쳐도_새_사진이_남는다() throws Exception {
        for (int round = 0; round < PURCHASE_ROUNDS; round++) {
            FamilyFixture family = saveFamily(0, 0);
            Long itemId = marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId();

            List<Outcome> outcomes = runConcurrently(
                () -> marketService.update(family.firstParentId(), itemId, null, PNG, "image/png"),
                () -> {
                    marketService.deactivate(family.secondParentId(), itemId);
                    return null;
                });

            assertAllSucceeded(outcomes, round);
            String updatedUrl = outcomes.stream().map(Outcome::result).filter(MarketItemResponse.class::isInstance)
                .map(result -> ((MarketItemResponse) result).imageUrl()).findFirst().orElseThrow();
            MarketItemResponse current = marketService.get(family.firstParentId(), itemId);
            assertThat(current.isActive()).as("round %d", round).isFalse();
            assertThat(current.imageUrl()).as("round %d", round).isEqualTo(updatedUrl);
            assertThat(marketService.loadItemImage(family.firstParentId(), itemId).contentType())
                .as("round %d", round).isEqualTo("image/png");
        }
    }

    private void assertAllSucceeded(List<Outcome> outcomes, int round) {
        assertThat(outcomes).as("round %d", round)
            .allSatisfy(outcome -> assertThat(outcome.error()).as("round %d", round).isNull());
    }

    private List<FamilyFixture> saveFamilies(int activeProducts, int inactiveProducts) {
        List<FamilyFixture> families = new ArrayList<>();
        for (int index = 0; index < BUYERS; index++) {
            families.add(saveFamily(activeProducts, inactiveProducts));
        }
        return families;
    }

    /** 가족마다 사진이 있는 상품을 하나 등록한다. 판매 중 상품이 11개 이하일 때만 쓴다. */
    private List<Long> createItems(List<FamilyFixture> families) {
        return families.stream()
            .map(family -> marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId())
            .toList();
    }

    /** 판매 중 11개인 가족에도 사진이 있는 상품을 하나 두려고, 사진 없는 상품 하나를 판매 중지한 뒤 등록한다. */
    private List<Long> createItemsWithoutLimit(List<FamilyFixture> families) {
        List<Long> itemIds = new ArrayList<>();
        for (FamilyFixture family : families) {
            Long withoutImage = marketProductRepository.findByFamilyIdAndActive(family.familyId(), true, Pageable.unpaged())
                .getContent().get(0).getId();
            marketService.deactivate(family.firstParentId(), withoutImage);
            itemIds.add(marketService.create(family.firstParentId(), json("떡볶이"), JPEG, "image/jpeg").itemId());
        }
        return itemIds;
    }

    private List<Long> purchaseItems(List<FamilyFixture> families, List<Long> itemIds) {
        List<Long> orderIds = new ArrayList<>();
        for (int index = 0; index < families.size(); index++) {
            orderIds.add(marketService.purchase(families.get(index).childId(), itemIds.get(index), 500L,
                UUID.randomUUID().toString()).orderId());
        }
        return orderIds;
    }

    private void assertAllPurchased(BuyersFixture fixture, List<Outcome> outcomes, int round) {
        assertThat(outcomes).as("round %d", round)
            .allSatisfy(outcome -> assertThat(outcome.error()).as("round %d", round).isNull());
        for (Long childId : fixture.childIds()) {
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(500);
        }
    }

    private List<Long> orderedItems(Long childId) {
        return orderHistRepository.findByUserIdInAndMarketProductIdIsNotNull(List.of(childId), Pageable.unpaged())
            .map(order -> order.getMarketProductId()).getContent();
    }

    /** 부모 한 명이 사진이 있는 상품을 자녀 수만큼 등록한 가족. 자녀 포인트는 1,000이고 상품은 500이다. */
    private BuyersFixture saveBuyers(int children) {
        BuyersFixture fixture = newTransaction().execute(status -> {
            User parent = userRepository.save(User.create("부모"));
            Family family = familyRepository.save(Family.create());
            familyMemberRepository.save(FamilyMember.create(family.getId(), parent.getId(), FamilyRole.PARENT));
            List<Long> childIds = new ArrayList<>();
            for (int index = 0; index < children; index++) {
                User child = User.createChild("자녀" + index, null);
                child.changePoint(1_000);
                child = userRepository.save(child);
                familyMemberRepository.save(FamilyMember.create(family.getId(), child.getId(), FamilyRole.CHILD));
                childIds.add(child.getId());
            }
            return new BuyersFixture(parent.getId(), childIds, new ArrayList<>());
        });
        for (int index = 0; index < children; index++) {
            fixture.itemIds().add(marketService.create(fixture.parentId(), json("상품" + index), JPEG, "image/jpeg").itemId());
        }
        return fixture;
    }

    private void assertOneSucceededAndOneExceeded(List<Outcome> outcomes, int round) {
        assertThat(outcomes).as("round %d", round).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).as("round %d", round).filteredOn(outcome -> !outcome.succeeded()).singleElement()
            .satisfies(outcome -> assertThat(outcome.error()).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MAX_ITEMS_EXCEEDED)));
    }

    /** 부모 두 명과 포인트 1,000인 자녀가 있는 가족에 판매 중·중지 상품을 만든다. 상품 사진은 없다. */
    private FamilyFixture saveFamily(int activeProducts, int inactiveProducts) {
        return newTransaction().execute(status -> {
            User firstParent = userRepository.save(User.create("첫째 부모"));
            User secondParent = userRepository.save(User.create("둘째 부모"));
            User child = User.createChild("자녀", null);
            child.changePoint(1_000);
            child = userRepository.save(child);
            Family family = familyRepository.save(Family.create());
            familyMemberRepository.save(FamilyMember.create(family.getId(), firstParent.getId(), FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(family.getId(), secondParent.getId(), FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(family.getId(), child.getId(), FamilyRole.CHILD));
            for (int index = 0; index < activeProducts; index++) {
                marketProductRepository.save(
                    MarketProduct.create(family.getId(), firstParent.getId(), "상품" + index, null, 100, null));
            }
            List<Long> inactiveIds = new ArrayList<>();
            for (int index = 0; index < inactiveProducts; index++) {
                MarketProduct product = MarketProduct.create(family.getId(), firstParent.getId(), "중지" + index, null, 100, null);
                product.changeActive(false);
                inactiveIds.add(marketProductRepository.save(product).getId());
            }
            return new FamilyFixture(family.getId(), firstParent.getId(), secondParent.getId(), child.getId(), inactiveIds);
        });
    }

    private long activeCount(Long familyId) {
        return marketProductRepository.countByFamilyIdAndActiveTrue(familyId);
    }

    /** 키 디렉터리(예: market-items/{id})에 있는 파일 이름. 디렉터리가 없으면 빈 목록이다. */
    private static List<String> files(String keyDirectory) {
        Path directory = imageDirectory.resolve(keyDirectory);
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static byte[] json(String name) {
        return ("{\"name\":\"" + name + "\",\"price\":500}").getBytes(StandardCharsets.UTF_8);
    }

    private List<Outcome> runConcurrently(Callable<?> first, Callable<?> second) throws InterruptedException {
        return runConcurrently(List.of(first, second));
    }

    /** 작업들을 배리어로 동시에 출발시키고, 각 결과(응답 또는 예외)를 모은다. */
    private List<Outcome> runConcurrently(List<Callable<?>> tasks) throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(tasks.size());
        List<Future<?>> futures = new ArrayList<>();
        for (Callable<?> task : tasks) {
            futures.add(executor.submit(() -> {
                barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return task.call();
            }));
        }
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<?> future : futures) {
            try {
                outcomes.add(new Outcome(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), null));
            } catch (ExecutionException exception) {
                outcomes.add(new Outcome(null, exception.getCause()));
            } catch (TimeoutException exception) {
                throw new AssertionError("마켓 요청이 제한 시간 안에 끝나지 않았습니다.", exception);
            }
        }
        return outcomes;
    }

    /** 현재 트랜잭션과 섞이지 않도록 다른 스레드(다른 커넥션·트랜잭션)에서 실행한다. */
    private <T> T runInOtherTransaction(Callable<T> task) {
        try {
            return executor.submit(task).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new AssertionError("다른 트랜잭션의 조회가 실패했습니다.", exception);
        }
    }

    private record BuyersFixture(Long parentId, List<Long> childIds, List<Long> itemIds) {
    }

    private record FamilyFixture(Long familyId, Long firstParentId, Long secondParentId, Long childId,
                                 List<Long> inactiveProductIds) {
    }

    private record Outcome(Object result, Throwable error) {

        boolean succeeded() {
            return error == null;
        }
    }
}
