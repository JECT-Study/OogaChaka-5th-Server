package com.ject.oogachaka.family.repository;

import com.ject.oogachaka.family.entity.Family;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FamilyRepository extends JpaRepository<Family, Long> {

    /** 가족 단위 작업을 직렬화할 때 가족 행을 잠근다. FamilyService.lockFamily를 통해 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select family from Family family where family.id = :id")
    Optional<Family> findByIdForUpdate(@Param("id") Long id);
}
