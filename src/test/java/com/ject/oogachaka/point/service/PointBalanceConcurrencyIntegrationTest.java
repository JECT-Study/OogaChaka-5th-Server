package com.ject.oogachaka.point.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointHistoryType;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.point.repository.PointHistSpecifications;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.service.UserService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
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

/**
 * 사용자 행 잠금(UserService.lockUser)이 실제 MySQL(REPEATABLE READ)에서 잔액 경쟁과 오래된 영속성 컨텍스트를 막는지 검증한다.
 * 각 스레드의 earn/spend는 서비스 프록시를 통해 별도 트랜잭션으로 커밋된다.
 */
class PointBalanceConcurrencyIntegrationTest extends MySqlIntegrationTest {

    // 스레드가 우연히 순서대로 실행된 라운드가 있어도 경쟁이 일어난 라운드를 충분히 포함하도록 반복한다.
    private static final int ROUNDS = 10;
    private static final long TIMEOUT_SECONDS = 30;

    @Autowired
    private PointService pointService;

    @Autowired
    private UserService userService;

    @Autowired
    private PointHistRepository pointHistRepository;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    // 잔액 100에서 두 요청이 동시에 70씩 쓰면 하나만 성공하고, 잔액 30과 이력 한 건만 남는다.
    @Test
    void 동시에_사용하면_한_건만_성공하고_나머지는_포인트_부족이다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(100);

            List<Outcome> outcomes = runConcurrently(
                () -> pointService.spend(childId, 70, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 1L),
                () -> pointService.spend(childId, 70, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 2L));

            List<PointLedgerEntry> successes = outcomes.stream().filter(Outcome::succeeded).map(Outcome::entry).toList();
            List<Throwable> failures = outcomes.stream().filter(outcome -> !outcome.succeeded()).map(Outcome::error).toList();
            assertThat(successes).as("round %d", round).singleElement().satisfies(entry -> {
                assertThat(entry.amount()).isEqualTo(-70);
                assertThat(entry.balance()).isEqualTo(30);
            });
            assertThat(failures).as("round %d", round).singleElement()
                .isInstanceOfSatisfying(BusinessException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_POINTS));
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(30);
            assertThat(histories(childId)).as("round %d", round).singleElement().satisfies(history -> {
                assertThat(history.getId()).isEqualTo(successes.get(0).pointHistoryId());
                assertThat(history.getAmount()).isEqualTo(-70);
                assertThat(history.getAfterPoint()).isEqualTo(30);
            });
        }
    }

    // 잔액 100에서 두 요청이 동시에 50씩 적립하면 둘 다 반영돼 200이 된다(lost update 없음).
    @Test
    void 동시에_적립하면_모두_반영된다() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long childId = saveChildWithPoint(100);

            List<Outcome> outcomes = runConcurrently(
                () -> pointService.earn(childId, 50, PointReason.TASK_REWARD, PointReferenceType.TASK, 1L),
                () -> pointService.earn(childId, 50, PointReason.TASK_REWARD, PointReferenceType.TASK, 2L));

            assertThat(outcomes).as("round %d", round).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            assertThat(outcomes).extracting(outcome -> outcome.entry().balance())
                .as("round %d", round).containsExactlyInAnyOrder(150L, 200L);
            assertThat(committedPoint(childId)).as("round %d", round).isEqualTo(200);
            assertThat(histories(childId)).as("round %d", round)
                .extracting(PointHist::getAmount, PointHist::getAfterPoint)
                .containsExactlyInAnyOrder(
                    tuple(50L, 150L),
                    tuple(50L, 200L));
        }
    }

    /*
     * CodeRabbit 지적 예시: 같은 트랜잭션에서 잔액 100을 먼저 읽어 둔 뒤 다른 트랜잭션이 80을 사용해 커밋하면,
     * 잠금 조회만으로는 영속성 컨텍스트의 사용자가 100으로 남는다. 다시 읽지 않으면 50을 빼 50으로 덮어쓴다.
     * 잠금 후 DB 잔액(20)을 다시 읽으므로 포인트 부족이어야 하고 잔액은 20으로 남아야 한다.
     */
    @Test
    void 먼저_읽은_잔액이_오래됐어도_잠근_뒤_DB_잔액으로_검증한다() throws Exception {
        Long childId = saveChildWithPoint(100);

        newTransaction().executeWithoutResult(status -> {
            assertThat(userService.getUser(childId).getPoint()).isEqualTo(100);

            PointLedgerEntry other = runInOtherTransaction(
                () -> pointService.spend(childId, 80, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 1L));
            assertThat(other.balance()).isEqualTo(20);

            assertThatThrownBy(() -> pointService.spend(childId, 50, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 2L))
                .isInstanceOfSatisfying(BusinessException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_POINTS));
            // 예외로 이미 롤백 전용이 된 트랜잭션을 명시적으로 롤백한다.
            status.setRollbackOnly();
        });

        assertThat(committedPoint(childId)).isEqualTo(20);
        assertThat(histories(childId)).singleElement().satisfies(history -> {
            assertThat(history.getAmount()).isEqualTo(-80);
            assertThat(history.getAfterPoint()).isEqualTo(20);
        });
    }

    /*
     * 사용자를 읽지 않았더라도 같은 트랜잭션에서 다른 테이블을 먼저 일반 조회하면 MySQL 스냅샷(read view)이 그때 고정된다.
     * 이후 다른 트랜잭션이 80을 사용해 커밋하면 일반 조회는 여전히 100을 본다.
     * 잠금 뒤 잔액을 일반 조회로 다시 읽으면 스냅샷 값 100으로 되돌아가므로, 잠금 조회 결과(20)로 검증해야 한다.
     */
    @Test
    void 다른_테이블을_먼저_읽은_트랜잭션도_잠근_뒤_최신_잔액으로_검증한다() throws Exception {
        Long childId = saveChildWithPoint(100);

        newTransaction().executeWithoutResult(status -> {
            // 사용자 행은 읽지 않고, 다른 테이블 조회로 스냅샷만 연다(구매 흐름이 상품·가족을 먼저 읽는 경우).
            assertThat(familyMemberRepository.findByUserId(childId)).isPresent();

            PointLedgerEntry other = runInOtherTransaction(
                () -> pointService.spend(childId, 80, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 1L));
            assertThat(other.balance()).isEqualTo(20);

            assertThatThrownBy(() -> pointService.spend(childId, 50, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 2L))
                .isInstanceOfSatisfying(BusinessException.class,
                    exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_POINTS));
            status.setRollbackOnly();
        });

        assertThat(committedPoint(childId)).isEqualTo(20);
        assertThat(histories(childId))
            .extracting(PointHist::getAmount, PointHist::getAfterPoint)
            .containsExactly(tuple(-80L, 20L));
    }

    // 한 트랜잭션에서 잔액을 두 번 바꿔도 첫 잠금 이후 값을 이어서 쓴다(두 번째 잠금이 스냅샷 값으로 되돌리지 않는다).
    @Test
    void 같은_트랜잭션에서_연속으로_바꿔도_잔액이_이어진다() throws Exception {
        Long childId = saveChildWithPoint(100);

        newTransaction().executeWithoutResult(status -> {
            assertThat(familyMemberRepository.findByUserId(childId)).isPresent();
            runInOtherTransaction(
                () -> pointService.spend(childId, 80, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 1L));

            assertThat(pointService.earn(childId, 30, PointReason.TASK_REWARD, PointReferenceType.TASK, 2L).balance())
                .isEqualTo(50);
            assertThat(pointService.spend(childId, 40, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 3L).balance())
                .isEqualTo(10);
        });

        assertThat(committedPoint(childId)).isEqualTo(10);
        assertThat(histories(childId))
            .extracting(PointHist::getAmount, PointHist::getAfterPoint)
            .containsExactlyInAnyOrder(tuple(-80L, 20L), tuple(30L, 50L), tuple(-40L, 10L));
    }

    /** 두 작업을 배리어로 동시에 출발시키고, 각 결과(성공 이력 또는 예외)를 모은다. */
    private List<Outcome> runConcurrently(Callable<PointLedgerEntry> first, Callable<PointLedgerEntry> second)
        throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<PointLedgerEntry>> futures = new ArrayList<>();
        for (Callable<PointLedgerEntry> task : List.of(first, second)) {
            futures.add(executor.submit(() -> {
                barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return task.call();
            }));
        }
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<PointLedgerEntry> future : futures) {
            try {
                outcomes.add(new Outcome(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), null));
            } catch (ExecutionException exception) {
                outcomes.add(new Outcome(null, exception.getCause()));
            } catch (TimeoutException exception) {
                throw new AssertionError("포인트 변경이 제한 시간 안에 끝나지 않았습니다.", exception);
            }
        }
        return outcomes;
    }

    /** 현재 트랜잭션과 섞이지 않도록 다른 스레드(다른 커넥션·트랜잭션)에서 실행하고 커밋을 기다린다. */
    private PointLedgerEntry runInOtherTransaction(Callable<PointLedgerEntry> task) {
        try {
            return executor.submit(task).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new AssertionError("다른 트랜잭션의 포인트 변경이 실패했습니다.", exception);
        }
    }

    private List<PointHist> histories(Long userId) {
        return pointHistRepository.findAll(PointHistSpecifications.history(userId, PointHistoryType.ALL, null, null));
    }

    private record Outcome(PointLedgerEntry entry, Throwable error) {

        boolean succeeded() {
            return error == null;
        }
    }
}
