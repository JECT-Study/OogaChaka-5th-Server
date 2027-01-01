package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.ject.oogachaka.family.dto.FamilyMemberResponse;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.enums.MissionTimelineKind;
import com.ject.oogachaka.mission.repository.MissionRepository;
import com.ject.oogachaka.mission.repository.MissionTimelineRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 이름 표시의 응답 조합만 대체한다. 트랜잭션 종료·실제 탈퇴는 별도 HTTP·SSE 통합 시험 대상이다. */
class MissionConversationNicknameTest {
    private FamilyService families;
    private MissionConversationService conversation;

    @BeforeEach
    void prepare() {
        var missions = mock(MissionRepository.class);
        var members = mock(FamilyMemberRepository.class);
        families = mock(FamilyService.class);
        var timeline = mock(MissionTimelineRepository.class);
        var mission = mock(Mission.class);
        var parent = FamilyMember.create(1L, 7L, FamilyRole.PARENT);
        var child = FamilyMember.create(1L, 8L, FamilyRole.CHILD);
        when(mission.getFamilyId()).thenReturn(1L);
        when(mission.getAssignedChildId()).thenReturn(8L);
        when(missions.findForUpdateById(10L)).thenReturn(Optional.of(mission));
        when(members.findByUserId(7L)).thenReturn(Optional.of(parent));
        when(members.findByUserId(8L)).thenReturn(Optional.of(child));
        when(families.getFamilyMemberByUserId(7L)).thenReturn(parent);
        when(families.getFamilyMemberByUserId(8L)).thenReturn(child);
        when(timeline.listAfter(10L, 0L, 31)).thenReturn(List.of(item(1L), item(2L)));
        conversation = new MissionConversationService(missions, members, families, timeline);
    }

    // 같은 발신자가 반복돼도 현재 가족 보기를 한 번만 읽고, 보기에서 빠진 발신자의 이름만 null로 둔다.
    @Test
    void 현재_가족_보기에_없는_발신자는_예외조회없이_이름만_null이다() {
        when(families.getMyFamily(8L)).thenReturn(new FamilyResponse(1L, null, null,
            List.of(new FamilyMemberResponse(7L, "현재 보호자", null, FamilyRole.PARENT, true))));
        var response = conversation.list(7L, 10L, null, null);
        assertThat(response.items()).hasSize(2).allSatisfy(item -> {
            assertThat(item.senderNickname()).isNull();
            assertThat(item.senderRole()).isEqualTo(FamilyRole.PARENT);
        });
        verify(families, times(1)).getMyFamily(8L);
        verify(families, never()).getFamilyMemberByUserId(9L);
    }

    // 현재 자격 검사나 DB 실패는 이름 없음으로 바꾸지 않고 호출자에게 그대로 전파한다.
    @Test
    void 현재_가족_보기의_실제실패는_null로_숨기지않는다() {
        var failure = new org.springframework.dao.DataAccessResourceFailureException("시험 DB 오류");
        when(families.getMyFamily(8L)).thenThrow(failure);
        assertThatThrownBy(() -> conversation.list(7L, 10L, null, null)).isSameAs(failure);
    }

    private MissionTimelineItem item(long sequence) {
        return new MissionTimelineItem(sequence, 10L, sequence, MissionTimelineKind.TEXT, 9L, FamilyRole.PARENT,
            OffsetDateTime.parse("2026-01-01T00:00:00Z"), "내용", "key-" + sequence, null, null, null, null);
    }
}
