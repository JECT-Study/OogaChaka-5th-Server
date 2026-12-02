package com.ject.oogachaka.point.service;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.global.utils.PageRequests;
import com.ject.oogachaka.point.dto.PointBalanceResponse;
import com.ject.oogachaka.point.dto.PointHistoryItemResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointHistoryType;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.point.repository.PointHistSpecifications;
import com.ject.oogachaka.user.service.UserService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 포인트 잔액과 point_hist를 한 트랜잭션에서 맞춘다.
 * 미션 보상받기는 earn을, 소품·마켓 구매는 spend를 호출한다. 승인·반려와 보상받기 화면 흐름은 이 서비스가 처리하지 않는다.
 * referenceType은 TASK(미션 ID), CHARACTER(인벤토리 ID), MARKET(주문 ID)다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PointService {

    private static final Sort HISTORY_SORT = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final PointHistRepository pointHistRepository;
    private final UserService userService;
    private final FamilyService familyService;

    /** 적립. amount는 양수이며 이력 amount도 양수로 남긴다. */
    @Transactional
    public PointLedgerEntry earn(Long userId, long amount, PointReason reason,
                                 PointReferenceType referenceType, Long referenceId) {
        return change(userId, amount, reason, referenceType, referenceId);
    }

    /** 사용. amount는 차감할 양수이며 이력 amount는 음수로 남긴다. 잔액이 부족하면 이력도 남지 않는다. */
    @Transactional
    public PointLedgerEntry spend(Long userId, long amount, PointReason reason,
                                  PointReferenceType referenceType, Long referenceId) {
        requirePositive(amount);
        requireReference(reason, referenceType, referenceId);
        long balance = userService.applyPointDelta(userId, -amount);
        PointHist history = pointHistRepository.save(PointHist.create(
            userId, -amount, reason, referenceType, referenceId, balance));
        return PointLedgerEntry.from(history);
    }

    /** 홈·마켓 배지가 이력 없이 잔액만 읽도록 둔다. 자녀 본인 잔액이다. */
    public PointBalanceResponse getBalance(Long userId) {
        requireChild(userId);
        return new PointBalanceResponse(userService.getUser(userId).getPoint());
    }

    public PointHistoryResponse getHistory(Long userId, Integer page, Integer size, String type, String from, String to) {
        requireChild(userId);
        PointHistoryType historyType = parseType(type);
        LocalDateTime fromInclusive = parseTime(from);
        LocalDateTime toExclusive = parseTime(to);
        if (fromInclusive != null && toExclusive != null && !fromInclusive.isBefore(toExclusive)) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
        Page<PointHist> histories = pointHistRepository.findAll(
            PointHistSpecifications.history(userId, historyType, fromInclusive, toExclusive),
            PageRequests.of(page, size, HISTORY_SORT));
        return new PointHistoryResponse(
            userService.getUser(userId).getPoint(),
            histories.map(PointHistoryItemResponse::from).toList(),
            histories.getNumber(),
            histories.getSize(),
            histories.getTotalElements()
        );
    }

    private PointLedgerEntry change(Long userId, long amount, PointReason reason,
                                    PointReferenceType referenceType, Long referenceId) {
        requirePositive(amount);
        requireReference(reason, referenceType, referenceId);
        long balance = userService.applyPointDelta(userId, amount);
        PointHist history = pointHistRepository.save(PointHist.create(
            userId, amount, reason, referenceType, referenceId, balance));
        return PointLedgerEntry.from(history);
    }

    private void requireChild(Long userId) {
        FamilyMember member = familyService.getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.CHILD) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("포인트 금액은 1 이상이어야 합니다.");
        }
    }

    private static void requireReference(PointReason reason, PointReferenceType referenceType, Long referenceId) {
        if (reason == null || referenceType == null || referenceId == null || referenceId <= 0) {
            throw new IllegalArgumentException("포인트 이력의 사유와 참조는 함께 있어야 합니다.");
        }
    }

    private static PointHistoryType parseType(String type) {
        if (type == null || type.isBlank()) {
            return PointHistoryType.ALL;
        }
        try {
            return PointHistoryType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
    }

    /** ISO 8601에 오프셋이 있어야 한다. 비교는 UTC 기준 시각으로 한다. */
    private static LocalDateTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value.trim()).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException exception) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
    }
}
