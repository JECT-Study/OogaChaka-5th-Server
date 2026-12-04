package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.LockMode;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 사용자 잔액 잠금과 증감을 검증한다. 사용자 저장소·EntityManager·Hibernate 세션은 목 객체다.
 * 실제 MySQL 잠금·스냅샷 동작은 UserLockIntegrationTest와 PointBalanceConcurrencyIntegrationTest가 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private EntityManager entityManager;

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    private SessionImplementor session;

    @Mock
    private EntityPersister persister;

    @Mock
    private PersistenceContext persistenceContext;

    @Mock
    private EntityKey entityKey;

    @Mock
    private EntityEntry entityEntry;

    private UserService userService;

    // SessionImplementor도 EntityManager라서 @InjectMocks는 entityManager 대신 session을 넣을 수 있으므로 직접 만든다.
    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, entityManager);
    }

    // 영속성 컨텍스트에 없는 사용자는 잠금 조회 한 번으로 읽고, 차감된 잔액을 반환하고 사용자에 남긴다.
    @Test
    void 잔액을_차감한다() {
        User user = userWithPoint(100);
        givenManagedUser(1L, null);
        when(entityManager.find(User.class, 1L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(user);

        assertThat(userService.applyPointDelta(1L, -30)).isEqualTo(70);
        assertThat(user.getPoint()).isEqualTo(70);
        verify(entityManager, never()).flush();
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
        verify(userRepository, never()).findById(any());
    }

    // 잠그지 않고 읽어 둔 깨끗한 사용자는 flush 없이 잠금과 함께 다시 읽는다.
    @Test
    void 읽어_둔_사용자는_flush_없이_잠금과_함께_다시_읽는다() {
        User user = userWithPoint(100);
        givenManagedUser(1L, user);
        givenEntry(user, LockMode.READ, null);

        assertThat(userService.lockUser(1L)).isSameAs(user);
        verify(entityManager).refresh(user, LockModeType.PESSIMISTIC_WRITE);
        verify(entityManager, never()).flush();
        verify(entityManager, never()).find(any(), any(), any(LockModeType.class));
    }

    // 잠그기 전에 바뀐 상태가 있으면 오래된 값을 쓰거나 버리지 않도록 flush·refresh 없이 거절한다.
    @Test
    void 잠금_전에_바뀐_사용자_상태가_있으면_예외를_던진다() {
        User user = userWithPoint(100);
        givenManagedUser(1L, user);
        givenEntry(user, LockMode.READ, new int[] {0});

        assertThatThrownBy(() -> userService.applyPointDelta(1L, -30))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("잠금 전에 바뀐 사용자 상태");
        assertThat(user.getPoint()).isEqualTo(100);
        verify(entityManager, never()).flush();
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
    }

    // 이 트랜잭션에서 이미 행 잠금을 가진 사용자는 다시 읽지도, 변경 여부를 검사하지도 않는다.
    // 잠금 조회(PESSIMISTIC_WRITE·PESSIMISTIC_FORCE_INCREMENT)뿐 아니라, 잠근 뒤 바꾼 잔액을 flush해 UPDATE를 실행한
    // 사용자(Hibernate가 WRITE로 바꾼다)도 잠긴 것이다. 잠금 없는 재조회는 스냅샷 값으로 되돌리기 때문이다.
    @ParameterizedTest
    @EnumSource(value = LockMode.class, names = {"WRITE", "PESSIMISTIC_WRITE", "PESSIMISTIC_FORCE_INCREMENT"})
    void 이미_잠근_사용자는_다시_읽지_않는다(LockMode lockMode) {
        User user = userWithPoint(50);
        givenManagedUser(1L, user);
        when(persistenceContext.getEntry(user)).thenReturn(entityEntry);
        when(entityEntry.getLockMode()).thenReturn(lockMode);

        assertThat(userService.applyPointDelta(1L, -40)).isEqualTo(10);
        verify(entityManager, never()).flush();
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
        verify(entityManager, never()).find(any(), any(), any(LockModeType.class));
        verify(persister, never()).findDirty(any(), any(), any(), any());
    }

    // 차감 결과가 음수면 잔액을 바꾸지 않고 포인트 부족으로 거절한다.
    @Test
    void 잔액이_부족하면_변경하지_않는다() {
        User user = userWithPoint(10);
        givenManagedUser(1L, null);
        when(entityManager.find(User.class, 1L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(user);

        assertThatThrownBy(() -> userService.applyPointDelta(1L, -11))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
        assertThat(user.getPoint()).isEqualTo(10);
    }

    // 없는 사용자는 잔액을 바꾸기 전에 사용자 없음으로 거절한다.
    @Test
    void 사용자가_없으면_예외를_던진다() {
        givenManagedUser(9L, null);
        when(entityManager.find(User.class, 9L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(null);

        assertThatThrownBy(() -> userService.lockUser(9L))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    // long 범위를 넘는 적립은 잔액을 바꾸지 않고 거절한다.
    @Test
    void 잔액이_넘치면_변경하지_않는다() {
        User user = userWithPoint(Long.MAX_VALUE);
        givenManagedUser(1L, null);
        when(entityManager.find(User.class, 1L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(user);

        assertThatThrownBy(() -> userService.applyPointDelta(1L, 1))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.POINT_OVERFLOW);
        assertThat(user.getPoint()).isEqualTo(Long.MAX_VALUE);
    }

    /** 영속성 컨텍스트에서 userId로 찾은 사용자를 정한다. null이면 아직 관리하지 않는 사용자다. */
    private void givenManagedUser(Long userId, User managed) {
        when(entityManager.unwrap(SessionImplementor.class)).thenReturn(session);
        when(session.getFactory().getMappingMetamodel().getEntityDescriptor(User.class)).thenReturn(persister);
        when(session.generateEntityKey(userId, persister)).thenReturn(entityKey);
        when(session.getPersistenceContextInternal()).thenReturn(persistenceContext);
        when(persistenceContext.getEntity(entityKey)).thenReturn(managed);
    }

    /** 관리 중인 사용자의 잠금 모드와 변경 여부(findDirty 결과, null이면 변경 없음)를 정한다. */
    private void givenEntry(User user, LockMode lockMode, int[] dirtyProperties) {
        Object[] loadedState = {user.getPoint()};
        Object[] currentState = {user.getPoint()};
        when(persistenceContext.getEntry(user)).thenReturn(entityEntry);
        when(entityEntry.getLockMode()).thenReturn(lockMode);
        when(entityEntry.getLoadedState()).thenReturn(loadedState);
        when(entityEntry.getPersister()).thenReturn(persister);
        when(persister.getValues(user)).thenReturn(currentState);
        when(persister.findDirty(currentState, loadedState, user, session)).thenReturn(dirtyProperties);
    }

    private static User userWithPoint(long point) {
        User user = User.create("차카");
        ReflectionTestUtils.setField(user, "point", point);
        return user;
    }
}
