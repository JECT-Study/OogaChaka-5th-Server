package com.ject.oogachaka.mission.enums;

/**
 * 미션 상태
 */
public enum MissionStatus {
    /** 자녀가 등록을 요청함(부모 승인 대기) */
    PROPOSED,

    /** 부모가 등록 요청을 반려함 */
    PROPOSAL_REJECTED,

    /** 진행 중(부모가 만들었거나 등록 요청이 승인됨) */
    TODO,

    /** 자녀가 완료 인증을 보냄(부모 확인 대기) */
    VERIFICATION_REQUESTED,

    /** 부모가 완료 인증을 반려함(재도전 가능) */
    REJECTED,

    /** 부모가 완료 인증을 승인함 */
    COMPLETED
}
