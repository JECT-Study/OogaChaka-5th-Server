package com.ject.oogachaka.mission.service;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.repository.MissionRepository;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MissionService {

    private final MissionRepository missionRepository;

    // 마감 알림 대상. 종료일이 그 날짜이고 자녀가 아직 인증을 보내지 않은(TODO·REJECTED) 미션이다.
    public List<Mission> listMissionsDueForReminder(LocalDate endDate) {
        return missionRepository.findAllByEndAtAndStatusIn(endDate.atStartOfDay(), List.of(MissionStatus.TODO, MissionStatus.REJECTED));
    }
}
