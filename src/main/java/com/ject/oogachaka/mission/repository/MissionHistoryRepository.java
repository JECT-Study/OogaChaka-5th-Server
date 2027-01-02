package com.ject.oogachaka.mission.repository;

import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionStatus;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MissionHistoryRepository extends JpaRepository<MissionHistory, Long> {

    List<MissionHistory> findAllByMissionIdOrderByIdAsc(Long missionId);

    boolean existsByMissionIdAndActionTypeIn(Long missionId, Collection<MissionActionType> actionTypes);

    // 지정한 행동 이력이 한 번이라도 있는 미션을 그 행동의 마지막 이력 ID 내림차순으로 찾는다.
    // 미션의 최종 행동이 지정한 행동이어야 하는 것은 아니다. date가 null이면 기간 조건을 적용하지 않는다.
    @Query("""
        select h.missionId from MissionHistory h join Mission m on m.id = h.missionId
        where m.familyId = :familyId and h.actionType in :actionTypes and m.status in :statuses
          and (:date is null or (m.startAt <= :date and m.endAt >= :date))
        group by h.missionId
        order by max(h.id) desc""")
    List<Long> findMissionIdsWithActionsOrderByLatestMatchingHistory(@Param("familyId") Long familyId,
        @Param("actionTypes") Collection<MissionActionType> actionTypes,
        @Param("statuses") Collection<MissionStatus> statuses,
        @Param("date") LocalDateTime date);
}
