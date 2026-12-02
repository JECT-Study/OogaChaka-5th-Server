package com.ject.oogachaka.user.service;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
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

    /** 포인트 변경 전에 사용자 행을 잠근다. 같은 트랜잭션의 이후 잠금과 함께 쓴다. */
    @Transactional
    public User lockUser(Long userId) {
        return userRepository.findByIdForUpdate(userId)
            .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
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
