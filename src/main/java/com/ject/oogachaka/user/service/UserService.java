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
     * 포인트 변경 전에 사용자 행을 잠그고 잔액을 다시 읽는다.
     * 같은 영속성 컨텍스트에 먼저 읽힌 사용자는 잠금 쿼리만으로는 메모리 값이 바뀌지 않는다.
     * 이 트랜잭션의 미반영 변경을 먼저 쓴 뒤, 잠금 조회로 DB 잔액을 다시 올린다.
     */
    @Transactional
    public User lockUser(Long userId) {
        User user = userRepository.findByIdForUpdate(userId)
            .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        entityManager.flush();
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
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
