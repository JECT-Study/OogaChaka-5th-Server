package com.ject.oogachaka.mission.repository;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.enums.MissionStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MissionRepository extends JpaRepository<Mission, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Mission> findForUpdateById(Long id);

    List<Mission> findAllByEndAtAndStatusIn(LocalDateTime endAt, Collection<MissionStatus> statuses);

    @Query("""
        select m from Mission m
        where m.familyId = :familyId and m.status in :statuses
          and m.startAt is not null and m.endAt is not null
          and (:date is null or (m.startAt <= :date and m.endAt >= :date))
        order by m.id""")
    List<Mission> findAllForList(@Param("familyId") Long familyId, @Param("statuses") Collection<MissionStatus> statuses,
                                @Param("date") LocalDateTime date);
}
