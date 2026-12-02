package com.ject.oogachaka.user.repository;

import com.ject.oogachaka.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

/** 잔액 변경용 행 잠금은 UserService.lockUser가 refresh(PESSIMISTIC_WRITE)로 한다. */
public interface UserRepository extends JpaRepository<User, Long> {
}
