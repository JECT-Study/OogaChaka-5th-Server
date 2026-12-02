package com.ject.oogachaka.point.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.point.repository.PointHistRepository;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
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

        PointLedgerEntry entry = pointService.earn(3L, 100, PointReason.TASK_REWARD, PointReferenceType.MISSION, 4L);

        assertThat(entry.pointHistoryId()).isEqualTo(9L);
        assertThat(entry.amount()).isEqualTo(100);
        assertThat(entry.balance()).isEqualTo(100);
        ArgumentCaptor<PointHist> saved = ArgumentCaptor.forClass(PointHist.class);
        verify(pointHistRepository).save(saved.capture());
        assertThat(saved.getValue().getAmount()).isEqualTo(100);
        assertThat(saved.getValue().getReason()).isEqualTo(PointReason.TASK_REWARD);
        assertThat(saved.getValue().getPointReferenceType()).isEqualTo(PointReferenceType.MISSION);
        assertThat(saved.getValue().getPointReferenceId()).isEqualTo(4L);
        assertThat(saved.getValue().getAfterPoint()).isEqualTo(100);
    }

    // 사용은 잔액을 양수만큼 차감하고 이력 amount는 음수로 남긴다.
    @Test
    void 사용하면_음수_이력을_남긴다() {
        when(userService.applyPointDelta(3L, -40)).thenReturn(60L);
        when(pointHistRepository.save(any(PointHist.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PointLedgerEntry entry = pointService.spend(
            3L, 40, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET_ORDER, 7L);

        assertThat(entry.amount()).isEqualTo(-40);
        assertThat(entry.balance()).isEqualTo(60);
        assertThat(entry.referenceType()).isEqualTo(PointReferenceType.MARKET_ORDER);
    }

    // 잔액 부족으로 차감이 실패하면 이력을 남기지 않는다.
    @Test
    void 잔액이_부족하면_이력을_남기지_않는다() {
        when(userService.applyPointDelta(3L, -40)).thenThrow(new BusinessException(ErrorCode.INSUFFICIENT_POINTS));

        assertThatThrownBy(() -> pointService.spend(
            3L, 40, PointReason.CHARACTER_PURCHASE, PointReferenceType.CHARACTER_ITEM, 5L))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
        verify(pointHistRepository, never()).save(any());
    }

    // 0 이하 금액과 참조 누락은 잔액을 바꾸기 전에 거절한다.
    @Test
    void 금액이나_참조가_없으면_거절한다() {
        assertThatThrownBy(() -> pointService.earn(3L, 0, PointReason.TASK_REWARD, PointReferenceType.MISSION, 1L))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> pointService.spend(3L, 10, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET_ORDER, null))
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
        PointHist history = PointHist.create(3L, -500, PointReason.MARKET_PURCHASE, PointReferenceType.MARKET_ORDER, 7L, 500);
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
        assertThat(response.items().get(0).referenceType()).isEqualTo("MARKET_ORDER");
        assertThat(response.items().get(0).createdAt()).isEqualTo(OffsetDateTime.parse("2026-10-29T13:40:00Z"));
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
        verify(pointHistRepository, never()).findAll(org.mockito.ArgumentMatchers.<Specification<PointHist>>any(), any(Pageable.class));
    }
}
