package com.ject.oogachaka.user.repository;

import com.ject.oogachaka.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

/** 잔액 변경용 행 잠금은 UserService.lockUser가 EntityManager의 PESSIMISTIC_WRITE 조회로 한다. */
public interface UserRepository extends JpaRepository<User, Long> {
}
