package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 사용자 잔액 잠금과 증감을 검증한다. 사용자 저장소는 목 객체다.
 * 실제 MySQL 잠금·스냅샷 동작은 PointBalanceConcurrencyIntegrationTest가 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private EntityManager entityManager;

    @InjectMocks
    private UserService userService;

    // 잠근 잔액에 음수 증감을 반영하면 차감된 잔액을 반환하고 사용자에 남긴다.
    // 아직 잠그지 않은 사용자는 미반영 변경을 쓴 뒤 잠금 조회로 다시 읽는다.
    @Test
    void 잔액을_차감한다() {
        User user = userWithPoint(100);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(entityManager.getLockMode(user)).thenReturn(LockModeType.OPTIMISTIC);

        assertThat(userService.applyPointDelta(1L, -30)).isEqualTo(70);
        assertThat(user.getPoint()).isEqualTo(70);
        InOrder order = inOrder(entityManager);
        order.verify(entityManager).flush();
        order.verify(entityManager).refresh(user, LockModeType.PESSIMISTIC_WRITE);
    }

    // 이 트랜잭션에서 이미 잠근 사용자는 다시 읽지 않는다. 잠금 없는 재조회가 스냅샷 값으로 되돌리기 때문이다.
    @Test
    void 이미_잠근_사용자는_다시_읽지_않는다() {
        User user = userWithPoint(50);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(entityManager.getLockMode(user)).thenReturn(LockModeType.PESSIMISTIC_WRITE);

        assertThat(userService.applyPointDelta(1L, -40)).isEqualTo(10);
        verify(entityManager, never()).flush();
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
    }

    // 차감 결과가 음수면 잔액을 바꾸지 않고 포인트 부족으로 거절한다.
    @Test
    void 잔액이_부족하면_변경하지_않는다() {
        User user = userWithPoint(10);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> userService.applyPointDelta(1L, -11))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
        assertThat(user.getPoint()).isEqualTo(10);
    }

    // 없는 사용자는 잔액을 바꾸기 전에 사용자 없음으로 거절한다.
    @Test
    void 사용자가_없으면_예외를_던진다() {
        when(userRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.lockUser(9L))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    // long 범위를 넘는 적립은 잔액을 바꾸지 않고 거절한다.
    @Test
    void 잔액이_넘치면_변경하지_않는다() {
        User user = userWithPoint(Long.MAX_VALUE);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> userService.applyPointDelta(1L, 1))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.POINT_OVERFLOW);
        assertThat(user.getPoint()).isEqualTo(Long.MAX_VALUE);
    }

    private static User userWithPoint(long point) {
        User user = User.create("차카");
        ReflectionTestUtils.setField(user, "point", point);
        return user;
    }
}
