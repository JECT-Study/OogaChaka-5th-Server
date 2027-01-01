package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionTimelineKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

public record MissionTimelineItem(
    @Schema(description = "타임라인 항목 ID. 미션 이력 ID와 별개다.", example = "81") Long id,
    @Schema(description = "미션 ID", example = "10") Long missionId,
    @Schema(description = "미션 안의 증가하는 순번. 정렬·재접속 기준이며 서버 시각이 같아도 순서가 유지된다.", example = "3") long sequence,
    @Schema(description = "TEXT는 일반 문자, HISTORY는 인증·반려·승인 등의 이력") MissionTimelineKind kind,
    @Schema(description = "서버가 인증 정보 또는 원래 이력에서 정한 발신자 사용자 ID", example = "8") Long senderUserId,
    @Schema(description = "전송 당시 역할. 탈퇴 뒤에도 원래 역할을 보존한다.") FamilyRole senderRole,
    @Schema(description = "서버가 저장한 UTC 시각. 재전송 때 바뀌지 않는다.", example = "2026-12-29T00:01:02.123456Z") OffsetDateTime createdAt,
    @Schema(description = "문자 본문 또는 인증 메시지·반려 사유. 미션 이력은 null일 수 있다.") String text,
    @Schema(description = "문자 재시도 키. HISTORY는 null이다.") String clientMessageId,
    @Schema(description = "원래 미션 이력 ID. TEXT는 null이다.") Long historyId,
    @Schema(description = "원래 이력 유형. TEXT는 null이다.") MissionActionType actionType,
    @Schema(description = "인증 사진 URL. 업로드 파일은 Bearer 인증이 필요한 /api/v1/images/{id}. TEXT는 null이다.") String imageUrl,
    @Schema(description = "현재 같은 가족에서 조회 가능한 활성 발신자의 현재 닉네임. 탈퇴·조회 불가·다른 가족이면 null이며 당시 역할로 표시한다. 과거 닉네임은 저장하지 않는다.") String senderNickname) {

    public MissionTimelineItem withSenderNickname(String nickname) {
        return new MissionTimelineItem(id, missionId, sequence, kind, senderUserId, senderRole, createdAt,
            text, clientMessageId, historyId, actionType, imageUrl, nickname);
    }
}
