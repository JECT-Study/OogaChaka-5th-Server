package com.ject.oogachaka.mission.service;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.dto.MissionTextRequest;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.dto.MissionTimelineResponse;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.repository.MissionRepository;
import com.ject.oogachaka.mission.repository.MissionTimelineRepository;
import com.ject.oogachaka.family.dto.FamilyMemberResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MissionConversationService {

    private final MissionRepository missions;
    private final FamilyMemberRepository members;
    private final FamilyService families;
    private final MissionTimelineRepository timeline;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MissionTimelineItem sendText(Long userId, Long missionId, MissionTextRequest request) {
        Access access = authorizeAndLock(userId, missionId);
        validate(request);
        var previous = timeline.findText(missionId, userId, request.clientMessageId());
        if (previous.isPresent()) {
            if (!previous.get().text().equals(request.text())) {
                throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
            }
            return previous.get().withSenderNickname(currentNickname(access.mission(), userId));
        }
        // 일반 문자는 미션 상태·기존 인증 이력·이벤트·보상 서비스를 호출하지 않는다.
        return timeline.insertText(missionId, userId, access.role(), request.clientMessageId(), request.text())
            .withSenderNickname(currentNickname(access.mission(), userId));
    }

    // 조회도 가족 → 미션 잠금을 유지해 탈퇴·삭제와 직렬화한다. 잠금 때문에 JDBC 읽기 전용으로 열지 않는다.
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 3)
    public MissionTimelineResponse list(Long userId, Long missionId, String cursor, Integer size) {
        Access access = authorizeAndLock(userId, missionId);
        int limit = size == null ? 30 : size;
        if (limit < 1 || limit > 100) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
        long sequence = decode(missionId, cursor);
        if (sequence != 0 && !timeline.containsSequence(missionId, sequence)) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
        List<MissionTimelineItem> found = timeline.listAfter(missionId, sequence, limit + 1);
        boolean hasMore = found.size() > limit;
        List<MissionTimelineItem> page = hasMore ? found.subList(0, limit) : found;
        Map<Long, FamilyMemberResponse> nicknames = currentNicknames(access.mission(),
            page.stream().map(MissionTimelineItem::senderUserId).toList());
        List<MissionTimelineItem> items = page.stream().map(item -> item.withSenderNickname(
            nicknames.containsKey(item.senderUserId()) ? nicknames.get(item.senderUserId()).nickname() : null)).toList();
        long last = items.isEmpty() ? sequence : items.get(items.size() - 1).sequence();
        return new MissionTimelineResponse(items, encode(missionId, last), hasMore);
    }

    private String currentNickname(Mission mission, Long senderId) {
        FamilyMemberResponse member = currentNicknames(mission, List.of(senderId)).get(senderId);
        return member == null ? null : member.nickname();
    }

    private Map<Long, FamilyMemberResponse> currentNicknames(Mission mission, Collection<Long> senderIds) {
        if (senderIds.isEmpty()) return Map.of();
        // 이미 검증한 담당 자녀의 현재 가족 보기다. 자녀 보기에는 초대 코드용 Redis 조회가 없다.
        // 가족 서비스의 이용 가능 계정 필터를 그대로 사용하며, 과거 발신자를 예외형 조회하지 않는다.
        var family = families.getMyFamily(mission.getAssignedChildId());
        if (!family.familyId().equals(mission.getFamilyId())) {
            throw new BusinessException(ErrorCode.MISSION_NOT_FOUND);
        }
        var wanted = new HashSet<>(senderIds);
        return family.members().stream()
            .filter(member -> wanted.contains(member.userId()))
            .filter(member -> member.familyRole() == FamilyRole.PARENT
                || (member.familyRole() == FamilyRole.CHILD && member.userId().equals(mission.getAssignedChildId())))
            .collect(Collectors.toMap(FamilyMemberResponse::userId, Function.identity()));
    }

    private Access authorizeAndLock(Long userId, Long missionId) {
        // 첫 조회에서는 사용자 엔티티를 읽지 않는다. 가족 잠금 대기 전의 이용 자격을 캐시하지 않는다.
        FamilyMember hint = members.findByUserId(userId).orElseGet(() -> families.getFamilyMemberByUserId(userId));
        try {
            families.lockFamily(hint.getFamilyId());
        } catch (BusinessException failure) {
            // 가족 종료와 겹친 경우 최신 이용 자격의 인증 오류를 우선한다.
            families.getFamilyMemberByUserId(userId);
            throw failure;
        }
        FamilyMember actor = families.getFamilyMemberByUserId(userId);
        Mission mission = missions.findForUpdateById(missionId)
            .filter(item -> actor.getFamilyId().equals(item.getFamilyId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.MISSION_NOT_FOUND));
        FamilyMember child = members.findByUserId(mission.getAssignedChildId())
            .filter(member -> member.getFamilyRole() == FamilyRole.CHILD && member.getFamilyId().equals(mission.getFamilyId()))
            .orElseThrow(() -> new BusinessException(ErrorCode.MISSION_NOT_FOUND));
        try {
            families.getFamilyMemberByUserId(child.getUserId());
        } catch (BusinessException unavailableChild) {
            throw new BusinessException(ErrorCode.MISSION_NOT_FOUND);
        }
        if (actor.getFamilyRole() != FamilyRole.PARENT
            && (actor.getFamilyRole() != FamilyRole.CHILD || !userId.equals(mission.getAssignedChildId()))) {
            throw new BusinessException(ErrorCode.MISSION_NOT_FOUND);
        }
        return new Access(mission, actor.getFamilyRole());
    }

    private static void validate(MissionTextRequest request) {
        if (request == null || request.clientMessageId() == null
            || !request.clientMessageId().matches("[A-Za-z0-9._:-]{1,64}") || request.text() == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String text = request.text();
        if (text.codePointCount(0, text.length()) > 1000 || text.codePoints().noneMatch(MissionConversationService::hasVisibleContent)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (++index >= text.length() || !Character.isLowSurrogate(text.charAt(index))) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }
            } else if (Character.isLowSurrogate(character)) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
        }
    }

    private static boolean hasVisibleContent(int code) {
        int type = Character.getType(code);
        return !Character.isWhitespace(code) && !Character.isSpaceChar(code)
            && type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE
            && code != 0x034F && code != 0x115F && code != 0x1160 && code != 0x3164 && code != 0xFFA0 && code != 0x2800
            && !(code >= 0x180B && code <= 0x180D) && code != 0x180F
            && !(code >= 0xFE00 && code <= 0xFE0F) && !(code >= 0xE0100 && code <= 0xE01EF);
    }

    public static String encode(Long missionId, long sequence) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("v1:" + missionId + ":" + sequence).getBytes(StandardCharsets.US_ASCII));
    }

    private static long decode(Long missionId, String cursor) {
        if (cursor == null) {
            return 0;
        }
        try {
            if (cursor.length() > 100) throw new IllegalArgumentException();
            String[] fields = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII).split(":", -1);
            if (fields.length != 3 || !fields[0].equals("v1") || !fields[1].equals(missionId.toString())) {
                throw new IllegalArgumentException();
            }
            long sequence = Long.parseLong(fields[2]);
            if (sequence < 0 || !encode(missionId, sequence).equals(cursor)) throw new IllegalArgumentException();
            return sequence;
        } catch (IllegalArgumentException failure) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
    }

    private record Access(Mission mission, FamilyRole role) {
    }
}
