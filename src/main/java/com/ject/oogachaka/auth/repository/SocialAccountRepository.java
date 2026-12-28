package com.ject.oogachaka.auth.repository;

import com.ject.oogachaka.auth.entity.SocialAccount;
import com.ject.oogachaka.auth.enums.AuthProvider;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

// 소셜 계정의 JPA 저장·조회 기능을 사용한다. Long은 SocialAccount의 DB 기본 키 타입이다.
public interface SocialAccountRepository extends JpaRepository<SocialAccount, Long> {

    // 종료된 연결은 기록으로만 보존하며 새 로그인에서 재사용하지 않는다.
    @Query("select s from SocialAccount s where s.authProvider = :provider and s.activeProviderUserIdHash = :hash")
    Optional<SocialAccount> findByAuthProviderAndProviderUserIdHash(@Param("provider") AuthProvider provider, @Param("hash") String providerUserIdHash);

    @Modifying(flushAutomatically = true)
    @Query("update SocialAccount s set s.retiredAt = :now where s.userId in :userIds and s.retiredAt is null")
    void retireForUsers(@Param("userIds") Collection<Long> userIds, @Param("now") LocalDateTime now);
}
