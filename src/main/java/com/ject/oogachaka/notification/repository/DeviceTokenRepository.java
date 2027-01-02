package com.ject.oogachaka.notification.repository;

import com.ject.oogachaka.notification.entity.DeviceToken;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceTokenRepository extends JpaRepository<DeviceToken, Long> {

    Optional<DeviceToken> findByTokenHash(String tokenHash);

    List<DeviceToken> findAllByUserIdIn(Collection<Long> userIds);

    // 기기 소유자 전환과 겹쳐도 삭제 시점의 소유자 조건을 SQL에서 다시 확인한다.
    @Modifying(flushAutomatically = true)
    @Query("delete from DeviceToken d where d.userId in :userIds")
    void deleteAllByUserIdIn(@Param("userIds") Collection<Long> userIds);

    void deleteByUserIdAndTokenHash(Long userId, String tokenHash);
}
