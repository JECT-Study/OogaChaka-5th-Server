package com.ject.oogachaka.user.repository;

import com.ject.oogachaka.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    @Modifying
    @Query("update User u set u.point = u.point + :amount where u.id = :id")
    void addPoint(@Param("id") Long id, @Param("amount") long amount);
}
