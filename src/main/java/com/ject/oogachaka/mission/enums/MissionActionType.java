package com.ject.oogachaka.mission.enums;

import com.ject.oogachaka.family.enums.FamilyRole;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 미션 이력의 행동 유형 */
@Getter
@RequiredArgsConstructor
public enum MissionActionType {
    /** 부모가 미션을 생성함 */
    CREATED(FamilyRole.PARENT),

    /** 자녀가 등록을 요청함 */
    REGISTRATION_REQUESTED(FamilyRole.CHILD),

    /** 자녀가 반려된 등록 요청을 고쳐 재요청함 */
    REGISTRATION_RESUBMITTED(FamilyRole.CHILD),

    /** 부모가 등록 요청을 승인함 */
    REGISTRATION_APPROVED(FamilyRole.PARENT),

    /** 부모가 사유를 남겨 등록 요청을 반려함 */
    REGISTRATION_REJECTED(FamilyRole.PARENT),

    /** 자녀가 사진·메시지로 완료 인증을 요청함 */
    COMPLETION_REQUESTED(FamilyRole.CHILD),

    /** 자녀가 반려 후 사진·메시지로 완료 인증에 재도전함 */
    COMPLETION_RETRIED(FamilyRole.CHILD),

    /** 부모가 완료 인증을 승인함 */
    COMPLETION_APPROVED(FamilyRole.PARENT),

    /** 부모가 사유를 남겨 완료 인증을 반려함 */
    COMPLETION_REJECTED(FamilyRole.PARENT);

    private final FamilyRole actorRole;
}
