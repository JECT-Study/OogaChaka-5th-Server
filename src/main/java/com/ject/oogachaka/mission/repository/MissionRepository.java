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

public interface MissionRepository extends JpaRepository<Mission, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Mission> findForUpdateById(Long id);

    List<Mission> findAllByEndAtAndStatusIn(LocalDateTime endAt, Collection<MissionStatus> statuses);
}
