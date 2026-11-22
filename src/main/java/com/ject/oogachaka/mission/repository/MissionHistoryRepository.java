package com.ject.oogachaka.mission.repository;

import com.ject.oogachaka.mission.entity.MissionHistory;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MissionHistoryRepository extends JpaRepository<MissionHistory, Long> {
}
