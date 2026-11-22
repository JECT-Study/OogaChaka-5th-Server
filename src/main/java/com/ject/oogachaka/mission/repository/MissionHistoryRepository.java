package com.ject.oogachaka.mission.repository;

import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MissionHistoryRepository extends JpaRepository<MissionHistory, Long> {

    List<MissionHistory> findAllByMissionIdOrderByIdAsc(Long missionId);

    @Query("""
        select h.missionId from MissionHistory h
        where h.actionType in :actionTypes
          and h.missionId in (select m.id from Mission m where m.familyId = :familyId)
        group by h.missionId
        order by max(h.id) desc""")
    List<Long> findMissionIdsByLatestAction(@Param("familyId") Long familyId,
                                            @Param("actionTypes") Collection<MissionActionType> actionTypes);
}
