package com.ject.oogachaka.mission.timeline;

import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.repository.MissionTimelineRepository;
import jakarta.persistence.PostPersist;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 이력 저장의 모든 JPA 경로에 적용한다. 별도 트랜잭션·비동기 작업·예외 복구를 만들지 않는다. */
@Component
public class MissionHistoryTimelineListener {

    private final MissionTimelineRepository timeline;

    public MissionHistoryTimelineListener(DataSource dataSource) {
        // JPA 슬라이스에서도 사용 가능한 동일 앱 DataSource다. JdbcTemplate은 바인딩된 커넥션에 참여한다.
        this.timeline = new MissionTimelineRepository(new JdbcTemplate(dataSource));
    }

    @PostPersist
    public void record(MissionHistory history) {
        timeline.appendHistory(history);
    }
}
