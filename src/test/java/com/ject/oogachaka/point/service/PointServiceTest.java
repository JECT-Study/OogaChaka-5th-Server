package com.ject.oogachaka.point.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.config.JpaConfig;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.point.dto.PointHistoryItemResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import org.springframework.data.mapping.context.PersistentEntities;
import org.springframework.test.util.ReflectionTestUtils;

/** 포인트 적립·사용이 잔액과 이력을 함께 남기는지, 이력 조회 조건을 검증한다. 저장소와 가족·사용자 서비스는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class PointServiceTest {

    @Mock
    private PointHistRepository pointHistRepository;

    @Mock
    private UserService userService;

    @Mock
    private FamilyService familyService;

    @InjectMocks
    private PointService pointService;

    // 적립은 양수 이력을 남기고 반영 후 잔액을 afterPoint로 저장한다.
    @Test
    void 적립하면_양수_이력을_남긴다() {
        when(userService.applyPointDelta(3L, 100)).thenReturn(100L);
        when(pointHistRepository.save(any(PointHist.class))).thenAnswer(invocation -> {
            PointHist history = invocation.getArgument(0);
            ReflectionTestUtils.setField(history, "id", 9L);
            return history;
        });

        PointLedgerEntry entry = pointService.earn(3L, 100, PointReason.TASK_REWARD, PointReferenceType.TASK, 4L);

        assertThat(entry.pointHistoryId()).isEqualTo(9L);
        assertThat(entry.amount()).isEqualTo(100);
        assertThat(entry.balance()).isEqualTo(100);
        ArgumentCaptor<PointHist> saved = ArgumentCaptor.forClass(PointHist.class);
        verify(pointHistRepository).save(saved.capture());
        assertThat(saved.getValue().getAmount()).isEqualTo(100);
        assertThat(saved.getValue().getReason()).isEqualTo(PointReason.TASK_REWARD);
        assertThat(saved.getValue().getPointReferenceType()).isEqualTo(PointReferenceType.TASK);
        assertThat(saved.getValue().getPointReferenceId()).isEqualTo(4L);
        assertThat(saved.getValue().getAfterPoint()).isEqualTo(100);
    }

    // 사용은 잔액을 양수만큼 차감하고 이력 amount는 음수로 남긴다.
    @Test
    void 사용하면_음수_이력을_남긴다() {
        when(userService.applyPointDelta(3L, -40)).thenReturn(60L);
        when(pointHistRepository.save(any(PointHist.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PointLedgerEntry entry = pointService.spend(
            3L, 40, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 7L);

        assertThat(entry.amount()).isEqualTo(-40);
        assertThat(entry.balance()).isEqualTo(60);
        assertThat(entry.referenceType()).isEqualTo(PointReferenceType.MARKET);
    }

    // 잔액 부족으로 차감이 실패하면 이력을 남기지 않는다.
    @Test
    void 잔액이_부족하면_이력을_남기지_않는다() {
        when(userService.applyPointDelta(3L, -40)).thenThrow(new BusinessException(ErrorCode.INSUFFICIENT_POINTS));

        assertThatThrownBy(() -> pointService.spend(
            3L, 40, PointReason.CHARACTER_PURCHASE, PointReferenceType.CHARACTER, 5L))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
        verify(pointHistRepository, never()).save(any());
    }

    // 0 이하 금액과 참조 누락은 잔액을 바꾸기 전에 거절한다.
    @Test
    void 금액이나_참조가_없으면_거절한다() {
        assertThatThrownBy(() -> pointService.earn(3L, 0, PointReason.TASK_REWARD, PointReferenceType.TASK, 1L))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> pointService.spend(3L, 10, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, null))
            .isInstanceOf(IllegalArgumentException.class);
        verify(userService, never()).applyPointDelta(any(), anyLong());
    }

    // 자녀의 이력 조회는 필터와 무관한 현재 잔액과 최신 이력을 함께 반환한다.
    @Test
    void 자녀_이력은_잔액과_함께_반환한다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(1L, 3L, FamilyRole.CHILD));
        User user = User.create("차카");
        user.changePoint(500);
        when(userService.getUser(3L)).thenReturn(user);
        PointHist history = PointHist.create(3L, -500, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 7L, 500);
        ReflectionTestUtils.setField(history, "id", 11L);
        ReflectionTestUtils.setField(history, "createdAt", LocalDateTime.parse("2026-10-29T13:40:00"));
        when(pointHistRepository.findAll(org.mockito.ArgumentMatchers.<Specification<PointHist>>any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(history)));

        PointHistoryResponse response = pointService.getHistory(
            3L, 0, 20, "SPEND", "2026-10-01T00:00:00Z", "2026-11-01T00:00:00Z");

        assertThat(response.balance()).isEqualTo(500);
        assertThat(response.totalElements()).isEqualTo(1);
        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).amount()).isEqualTo(-500);
        assertThat(response.items().get(0).reason()).isEqualTo("MARKET_PURCHASE");
        assertThat(response.items().get(0).referenceType()).isEqualTo("MARKET");
        assertThat(response.items().get(0).createdAt()).isEqualTo(OffsetDateTime.parse("2026-10-29T13:40:00Z"));
    }

    // JVM이 KST여도 적립·사용 이력의 createdAt은 UTC 감사 시각으로 남고, UTC 기간 조회와 응답이 같은 순간을 가리킨다.
    // 영속화 직전과 같은 AuditingEntityListener 경로로 createdAt을 채우고, 저장소에 넘긴 조회 조건의 경계와 비교한다.
    @Test
    void 이력_생성_시각은_UTC로_남고_UTC_기간으로_조회된다() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        try {
            // UTC로는 10월 31일 15:30, KST로는 11월 1일 00:30이다.
            Instant now = Instant.parse("2026-10-31T15:30:00Z");
            DateTimeProvider dateTimeProvider = new JpaConfig().utcDateTimeProvider(new StaticListableBeanFactory(
                Map.of("authClock", Clock.fixed(now, ZoneId.of("Asia/Seoul")))).getBeanProvider(Clock.class));
            AuditingEntityListener auditingListener = auditingListener(dateTimeProvider);
            when(userService.applyPointDelta(3L, 100)).thenReturn(100L);
            when(userService.applyPointDelta(3L, -40)).thenReturn(60L);
            when(pointHistRepository.save(any(PointHist.class))).thenAnswer(invocation -> {
                PointHist history = invocation.getArgument(0);
                auditingListener.touchForCreate(history);
                return history;
            });

            pointService.earn(3L, 100, PointReason.TASK_REWARD, PointReferenceType.TASK, 4L);
            pointService.spend(3L, 40, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET, 7L);

            ArgumentCaptor<PointHist> saved = ArgumentCaptor.forClass(PointHist.class);
            verify(pointHistRepository, times(2)).save(saved.capture());
            LocalDateTime createdAt = (LocalDateTime) dateTimeProvider.getNow().orElseThrow();
            assertThat(createdAt).isEqualTo(LocalDateTime.parse("2026-10-31T15:30:00"));
            assertThat(saved.getAllValues()).extracting(PointHist::getCreatedAt).containsOnly(createdAt);

            when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(1L, 3L, FamilyRole.CHILD));
            User user = User.create("차카");
            user.changePoint(60);
            when(userService.getUser(3L)).thenReturn(user);
            when(pointHistRepository.findAll(org.mockito.ArgumentMatchers.<Specification<PointHist>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(saved.getAllValues()));

            PointHistoryResponse response = pointService.getHistory(
                3L, 0, 20, "ALL", "2026-10-01T00:00:00Z", "2026-11-01T00:00:00Z");
            // KST 10월은 UTC 10월 31일 15:00에 끝나므로 같은 이력이 빠져야 한다.
            pointService.getHistory(3L, 0, 20, "ALL", "2026-10-01T00:00:00+09:00", "2026-11-01T00:00:00+09:00");

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Specification<PointHist>> conditions = ArgumentCaptor.forClass(Specification.class);
            verify(pointHistRepository, times(2)).findAll(conditions.capture(), any(Pageable.class));
            assertThat(withinPeriod(conditions.getAllValues().get(0), createdAt)).isTrue();
            assertThat(withinPeriod(conditions.getAllValues().get(1), createdAt)).isFalse();
            assertThat(response.items()).extracting(PointHistoryItemResponse::createdAt)
                .containsOnly(OffsetDateTime.parse("2026-10-31T15:30:00Z"));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    // 부모는 자녀 이력 API를 호출할 수 없다.
    @Test
    void 부모_이력_조회는_거절한다() {
        when(familyService.getFamilyMemberByUserId(1L)).thenReturn(FamilyMember.create(1L, 1L, FamilyRole.PARENT));

        assertThatThrownBy(() -> pointService.getBalance(1L))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.FORBIDDEN);
    }

    // 기간 순서가 바뀌거나 구분이 잘못되면 이력을 조회하지 않는다.
    @Test
    void 잘못된_조회_조건은_거절한다() {
        when(familyService.getFamilyMemberByUserId(3L)).thenReturn(FamilyMember.create(1L, 3L, FamilyRole.CHILD));

        assertThatThrownBy(() -> pointService.getHistory(3L, 0, 20, "ALL", "2026-11-01T00:00:00Z", "2026-10-01T00:00:00Z"))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY_PARAMETER);
        assertThatThrownBy(() -> pointService.getHistory(3L, -1, 20, "BONUS", null, null))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY_PARAMETER);
        assertThatThrownBy(() -> pointService.getHistory(3L, 0, 20, "ALL", "+999999999-12-31T23:59:59-18:00", null))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY_PARAMETER);
        verify(pointHistRepository, never()).findAll(org.mockito.ArgumentMatchers.<Specification<PointHist>>any(), any(Pageable.class));
    }

    /** 운영의 @EnableJpaAuditing과 같은 DateTimeProvider로 @CreatedDate를 채우는 리스너. DB 없이 영속화 직전 단계만 재현한다. */
    private static AuditingEntityListener auditingListener(DateTimeProvider dateTimeProvider) {
        AuditingHandler auditingHandler = new AuditingHandler(PersistentEntities.of());
        auditingHandler.setDateTimeProvider(dateTimeProvider);
        AuditingEntityListener listener = new AuditingEntityListener();
        listener.setAuditingHandler(() -> auditingHandler);
        return listener;
    }

    /** 저장소에 넘긴 조회 조건을 실행해 createdAt이 from 이상 to 미만 경계 안에 드는지 본다. */
    @SuppressWarnings("unchecked")
    private static boolean withinPeriod(Specification<PointHist> condition, LocalDateTime createdAt) {
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        condition.toPredicate(mock(Root.class), mock(CriteriaQuery.class), cb);
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(cb).greaterThanOrEqualTo(any(), from.capture());
        verify(cb).lessThan(any(), to.capture());
        return !createdAt.isBefore(from.getValue()) && createdAt.isBefore(to.getValue());
    }
}
