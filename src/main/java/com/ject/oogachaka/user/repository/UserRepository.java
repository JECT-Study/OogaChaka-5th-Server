package com.ject.oogachaka.user.repository;

import com.ject.oogachaka.user.entity.User;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 잔액 변경용 행 잠금은 UserService.lockUser가 EntityManager의 PESSIMISTIC_WRITE 조회로 한다. */
public interface UserRepository extends JpaRepository<User, Long> {

    @Modifying
    @Query("update User u set u.point = u.point + :amount where u.id = :id")
    void addPoint(@Param("id") Long id, @Param("amount") long amount);
    @Query("select u.id from User u where u.id in :userIds and u.pushEnabled = true")
    List<Long> findPushEnabledUserIds(@Param("userIds") Collection<Long> userIds);
}
