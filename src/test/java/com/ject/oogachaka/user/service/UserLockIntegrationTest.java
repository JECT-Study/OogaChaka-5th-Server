package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.LockMode;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자 행 잠금(UserService.lockUser)이 실제 MySQL(REPEATABLE READ)에서 최신 잔액을 읽고,
 * 잠금 전에 바뀐 사용자 상태를 잠금 없이 DB에 쓰지 않는지 검증한다.
 * 다른 트랜잭션의 커밋은 같은 스레드에서 현재 트랜잭션을 잠시 멈추고 새 트랜잭션(REQUIRES_NEW)으로 한다.
 */
class UserLockIntegrationTest extends MySqlIntegrationTest {

    @Autowired
    private UserService userService;

    @Autowired
    private PointService pointService;

    @Autowired
    private EntityManager entityManager;

    // 사용자 행은 읽지 않고 다른 테이블 조회로 스냅샷만 연 뒤, 다른 트랜잭션이 80을 써 잔액 20을 커밋한다.
    // 영속성 컨텍스트에 사용자가 없으므로 잠금 조회 한 번으로 스냅샷(100)이 아닌 최신 잔액(20)을 읽는다.
    @Test
    void 새_영속성_컨텍스트에서_잠그면_다른_트랜잭션이_커밋한_최신_잔액을_읽는다() {
        Long childId = saveChildWithPoint(100);

        newTransaction().executeWithoutResult(status -> {
            assertThat(familyMemberRepository.findByUserId(childId)).isPresent();
            commitInOtherTransaction(childId, -80);

            User user = userService.lockUser(childId);

            assertThat(user.getPoint()).isEqualTo(20);
            assertThat(entityManager.getLockMode(user)).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        });

        assertThat(committedPoint(childId)).isEqualTo(20);
    }

    /*
     * 잔액 100을 읽어 둔 뒤 다른 트랜잭션이 잔액 20을 커밋하고, 이 트랜잭션은 잠그지 않은 채 잔액을 999로 바꾼다.
     * 예전처럼 잠금 전에 flush하면 잠금 없이 읽은 값에서 만든 999가 써져 20을 덮어쓴다. 이제 lockUser는 flush 없이 거절해야 한다.
     * 같은 커넥션의 JDBC 잠금 조회(Hibernate flush를 일으키지 않음)는 자기 트랜잭션의 쓰기도 보므로, 20이면 쓰기가 없었던 것이다.
     */
    @Test
    void 잠금_전에_잔액을_바꾸고_잠그면_예외이고_DB_잔액은_그대로다() {
        Long childId = saveChildWithPoint(100);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);

        newTransaction().executeWithoutResult(status -> {
            User user = userService.getUser(childId);
            assertThat(user.getPoint()).isEqualTo(100);
            commitInOtherTransaction(childId, -80);
            user.changePoint(999);

            assertThatThrownBy(() -> userService.lockUser(childId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("잠금 전에 바뀐 사용자 상태");
            assertThat(jdbcTemplate.queryForObject(
                "select point from users where id = ? for update", Long.class, childId)).isEqualTo(20);
            // 예외로 이미 롤백 전용이 된 트랜잭션을 명시적으로 롤백한다.
            status.setRollbackOnly();
        });

        assertThat(committedPoint(childId)).isEqualTo(20);
    }

    // 잠그지 않고 읽어 둔 깨끗한 사용자(100)는 다른 트랜잭션이 커밋한 뒤 잠그면 같은 객체가 최신 잔액(20)으로 바뀐다.
    @Test
    void 이미_읽어_둔_사용자를_잠그면_최신_잔액으로_갱신된다() {
        Long childId = saveChildWithPoint(100);

        newTransaction().executeWithoutResult(status -> {
            User user = userService.getUser(childId);
            assertThat(user.getPoint()).isEqualTo(100);
            commitInOtherTransaction(childId, -80);
            assertThat(userService.getUser(childId).getPoint()).isEqualTo(100);

            User locked = userService.lockUser(childId);

            assertThat(locked).isSameAs(user);
            assertThat(locked.getPoint()).isEqualTo(20);
            assertThat(entityManager.getLockMode(locked)).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        });

        assertThat(committedPoint(childId)).isEqualTo(20);
    }

    /*
     * Codex 지적 예시: 적립 뒤 flush로 UPDATE를 실행하면 Hibernate(EntityEntryImpl.postUpdate)가 잠금 모드를
     * PESSIMISTIC_WRITE에서 WRITE로 바꾼다. 이를 잠기지 않은 것으로 보면 다음 변경 전에 refresh하고, refresh 뒤에도
     * WRITE가 남아 그다음 변경이 '잠금 전에 바뀐 상태'로 잘못 거절된다. UPDATE를 실행한 행은 이미 X 잠금이므로
     * flush 뒤 두 번 더 바꿔도 모두 성공하고 잔액이 이어져야 한다.
     */
    @Test
    void 적립을_flush한_뒤_두_번_더_바꿔도_잔액이_이어진다() {
        Long childId = saveChildWithPoint(100);

        newTransaction().executeWithoutResult(status -> {
            assertThat(pointService.earn(childId, 50, PointReason.TASK_REWARD, PointReferenceType.TASK, 1L).balance())
                .isEqualTo(150);
            entityManager.flush();
            User user = userService.getUser(childId);
            assertThat(entityManager.unwrap(Session.class).getCurrentLockMode(user)).isEqualTo(LockMode.WRITE);

            assertThat(pointService.spend(childId, 30, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 2L).balance())
                .isEqualTo(120);
            assertThat(pointService.earn(childId, 10, PointReason.TASK_REWARD, PointReferenceType.TASK, 3L).balance())
                .isEqualTo(130);
        });

        assertThat(committedPoint(childId)).isEqualTo(130);
    }

    /** 현재 트랜잭션을 멈추고 새 트랜잭션에서 잔액을 바꿔 커밋한다. 새 트랜잭션은 새 영속성 컨텍스트를 쓴다. */
    private void commitInOtherTransaction(Long userId, long delta) {
        TransactionTemplate other = newTransaction();
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        other.executeWithoutResult(status -> userService.applyPointDelta(userId, delta));
    }
}
