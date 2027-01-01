package com.ject.oogachaka.mission.entity;

import com.ject.oogachaka.global.entity.BaseCreatedEntity;
import com.ject.oogachaka.global.image.ImageUrls;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.timeline.MissionHistoryTimelineListener;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 미션 상태가 바뀌는 행동마다 한 행을 남기고 수정하지 않는다. */
@Getter
@Entity
@Table(name = "mission_hist")
@EntityListeners(MissionHistoryTimelineListener.class)
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MissionHistory extends BaseCreatedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long missionId;

    @Column(nullable = false)
    private Long actorUserId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private MissionActionType actionType;

    @Column(length = 255)
    private String message;

    @Column(length = 2048)
    private String imageUrl;

    @Column(length = 36, unique = true)
    private String imageId;

    public static MissionHistory create(Long missionId, Long actorUserId, MissionActionType actionType,
                                        String message, String imageUrl) {
        return create(missionId, actorUserId, actionType, message, imageUrl, null);
    }

    public static MissionHistory create(Long missionId, Long actorUserId, MissionActionType actionType,
                                        String message, String imageUrl, String imageId) {
        return MissionHistory.builder()
                .missionId(missionId)
                .actorUserId(actorUserId)
                .actionType(actionType)
                .message(message)
                .imageUrl(imageUrl)
                .imageId(imageId)
                .build();
    }

    public String getImageUrl() {
        return imageId == null ? imageUrl : ImageUrls.fromId(imageId);
    }
}
