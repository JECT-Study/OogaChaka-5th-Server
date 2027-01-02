package com.ject.oogachaka.user.service;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.dto.UserPushPreferenceRequest;
import com.ject.oogachaka.user.dto.UserPushPreferenceResponse;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.hibernate.LockMode;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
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

    /** 모든 기기의 access·refresh가 공유하는 DB 이용 자격이다. 없는 ID도 인증 실패로 처리한다. */
    public void requireAvailable(Long userId) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || !user.isAvailable()) {
            throw new BusinessException(ErrorCode.AUTH_TOKEN_INVALID);
        }
    }

    /** 발급·갱신·등록이 탈퇴 커밋 뒤에 이용 권한을 되살리지 못하도록 같은 사용자 행을 잠근다. */
    @Transactional
    public User lockAvailableUser(Long userId) {
        User user = lockUser(userId);
        if (!user.isAvailable()) {
            throw new BusinessException(ErrorCode.AUTH_TOKEN_INVALID);
        }
        return user;
    }

    public UserPushPreferenceResponse getPushPreference(Long userId) {
        return UserPushPreferenceResponse.from(getUser(userId));
    }

    @Transactional
    public UserPushPreferenceResponse updatePushPreference(Long userId, UserPushPreferenceRequest request) {
        User user = lockAvailableUser(userId);
        user.updatePushEnabled(request.enabled());
        return UserPushPreferenceResponse.from(user);
    }

    public Set<Long> listPushEnabledUserIds(Collection<Long> userIds) {
        return Set.copyOf(userRepository.findPushEnabledUserIds(userIds));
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
     * <ul>
     *   <li>영속성 컨텍스트에 없으면 잠금 조회 한 번으로 읽는다.</li>
     *   <li>잠그지 않고 읽어 둔 사용자는 잠금과 함께 다시 읽는다. 이때 flush하지 않는다.
     *       잠금 전에 바뀐 상태를 쓰면 오래된 값으로 다른 트랜잭션의 커밋을 덮어쓸 수 있으므로,
     *       그런 변경이 있으면 쓰지도 버리지도 않고 예외를 던진다. 잔액 변경은 이 메서드 뒤에서만 한다.</li>
     *   <li>이미 행 잠금을 가졌다면({@link #holdsRowLock}) 그 뒤 변경은 모두 이 영속성 컨텍스트에 있으므로 그대로 쓴다.
     *       다시 refresh하면 Hibernate가 잠금 절 없이 일반 조회해 스냅샷 값으로 되돌린다.</li>
     * </ul>
     */
    @Transactional
    public User lockUser(Long userId) {
        SessionImplementor session = entityManager.unwrap(SessionImplementor.class);
        EntityPersister persister = session.getFactory().getMappingMetamodel().getEntityDescriptor(User.class);
        PersistenceContext persistenceContext = session.getPersistenceContextInternal();
        // 영속성 컨텍스트만 확인하고 DB는 조회하지 않는다.
        User user = (User) persistenceContext.getEntity(session.generateEntityKey(userId, persister));
        if (user == null) {
            User locked = entityManager.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
            if (locked == null) {
                throw new BusinessException(ErrorCode.USER_NOT_FOUND);
            }
            return locked;
        }
        EntityEntry entry = persistenceContext.getEntry(user);
        if (holdsRowLock(entry.getLockMode())) {
            return user;
        }
        if (hasUnflushedChanges(entry, user, session)) {
            throw new IllegalStateException("잠금 전에 바뀐 사용자 상태가 있습니다. 사용자 변경은 잠금 뒤에 해야 합니다.");
        }
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        return user;
    }

    /**
     * 이 트랜잭션이 사용자 행의 배타(X) 잠금을 이미 가졌는지 Hibernate가 엔티티에 기록한 잠금 모드로 판단한다.
     * <ul>
     *   <li>PESSIMISTIC_WRITE·PESSIMISTIC_FORCE_INCREMENT: 잠금 조회(select ... for update)로 읽었다.</li>
     *   <li>WRITE: 이 트랜잭션이 그 행에 UPDATE나 INSERT를 실행했다. Hibernate는 UPDATE를 실행한 뒤
     *       EntityEntryImpl.postUpdate에서 잠금 모드를 WRITE로 바꾸고(잠금 조회로 얻은 PESSIMISTIC_WRITE도 덮어쓴다),
     *       INSERT한 엔티티도 WRITE로 등록한다. InnoDB는 UPDATE·INSERT한 행에 X 잠금을 걸어 트랜잭션 끝까지 유지하므로
     *       그 뒤 다른 트랜잭션은 이 행을 바꾸지 못하고, 영속성 컨텍스트의 값이 곧 DB 행의 최신 값이다.
     *       잔액 변경은 잠근 뒤에만 하므로(잠금 전 변경은 예외) WRITE가 된 UPDATE도 잠금 조회 값에서 나온 것이다.</li>
     * </ul>
     * 그 밖의 모드(NONE·READ·OPTIMISTIC 등)는 일반 조회로 읽었을 뿐 행 잠금이 없다.
     */
    private static boolean holdsRowLock(LockMode lockMode) {
        return lockMode == LockMode.WRITE
            || lockMode == LockMode.PESSIMISTIC_WRITE
            || lockMode == LockMode.PESSIMISTIC_FORCE_INCREMENT;
    }

    /** 읽어 둔 상태와 현재 값을 비교한다. 읽기 전용 엔티티는 읽어 둔 상태가 없고 flush되지도 않으므로 변경이 없다고 본다. */
    private static boolean hasUnflushedChanges(EntityEntry entry, User user, SessionImplementor session) {
        Object[] loadedState = entry.getLoadedState();
        if (loadedState == null) {
            return false;
        }
        EntityPersister persister = entry.getPersister();
        return persister.findDirty(persister.getValues(user), loadedState, user, session) != null;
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
