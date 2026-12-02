package com.ject.oogachaka.user.service;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepository;
    private final EntityManager entityManager;

    /** 소셜 계정과 같은 트랜잭션에서만 사용자를 생성한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public User createUser(String nickname) {
        return userRepository.save(User.create(nickname));
    }

    public User getUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    public List<User> listUsers(Collection<Long> userIds) {
        return userRepository.findAllById(userIds);
    }

    /** 가족 생성과 같은 트랜잭션에서만 부모가 정한 프로필로 자녀 사용자를 만든다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public User createChildUser(String nickname, String profileImageUrl) {
        return userRepository.save(User.createChild(nickname, profileImageUrl));
    }

    /**
     * 포인트 변경 전에 사용자 행을 잠그고, 잠금 조회(select ... for update)로 읽은 최신 잔액을 올린다.
     * MySQL REPEATABLE READ의 일반 조회는 트랜잭션의 첫 조회 시점 스냅샷을 보므로 잔액은 잠금 조회 결과여야 한다.
     * 이미 잠근 엔티티를 refresh하면 Hibernate가 잠금 절 없이 일반 조회해 스냅샷 값으로 되돌리므로,
     * 이 트랜잭션에서 아직 잠그지 않았을 때만 미반영 변경을 쓰고 잠금과 함께 다시 읽는다.
     * 이미 잠갔다면 그 뒤 변경은 모두 이 영속성 컨텍스트에 있으므로 그대로 쓴다.
     */
    @Transactional
    public User lockUser(Long userId) {
        User user = getUser(userId);
        if (entityManager.getLockMode(user) != LockModeType.PESSIMISTIC_WRITE) {
            entityManager.flush();
            entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        }
        return user;
    }

    /**
     * 잠근 사용자 잔액에 증감액을 반영한다. 결과는 0 이상이며, 넘치면 예외다.
     * 이력은 쓰지 않는다. 이력까지 필요한 적립·사용은 PointService를 통한다.
     */
    @Transactional
    public long applyPointDelta(Long userId, long delta) {
        User user = lockUser(userId);
        long updated;
        try {
            updated = Math.addExact(user.getPoint(), delta);
        } catch (ArithmeticException exception) {
            throw new BusinessException(ErrorCode.POINT_OVERFLOW);
        }
        if (updated < 0) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_POINTS);
        }
        user.changePoint(updated);
        return updated;
    }
}
