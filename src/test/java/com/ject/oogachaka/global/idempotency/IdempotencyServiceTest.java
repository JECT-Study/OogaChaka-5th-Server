package com.ject.oogachaka.global.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

/** 멱등 키가 최초 응답을 재사용하는지, 다른 요청이면 거절하는지 검증한다. 저장소는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    private IdempotencyService idempotencyService;

    @BeforeEach
    void setUp() {
        idempotencyService = new IdempotencyService(idempotencyRecordRepository, JsonMapper.builder().build());
    }

    // 처음 보는 키는 동작을 실행하고 응답 JSON을 저장한다.
    @Test
    void 처음_요청은_실행하고_저장한다() {
        when(idempotencyRecordRepository.findByUserIdAndScopeAndIdempotencyKey(3L, "MARKET_PURCHASE", "key-1"))
            .thenReturn(Optional.empty());
        when(idempotencyRecordRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        AtomicInteger calls = new AtomicInteger();

        Sample response = idempotencyService.execute(3L, "MARKET_PURCHASE", "key-1", "301:500", Sample.class,
            () -> {
                calls.incrementAndGet();
                return new Sample(7L, 500);
            });

        assertThat(calls).hasValue(1);
        assertThat(response).isEqualTo(new Sample(7L, 500));
        verify(idempotencyRecordRepository).saveAndFlush(any(IdempotencyRecord.class));
    }

    // 같은 키와 같은 요청 지문은 동작을 다시 실행하지 않고 저장본을 반환한다.
    @Test
    void 같은_키는_저장본을_반환한다() {
        Sample stored = new Sample(7L, 500);
        String json = JsonMapper.builder().build().writeValueAsString(stored);
        IdempotencyRecord record = IdempotencyRecord.create(
            3L, "MARKET_PURCHASE", "key-1", IdempotencyService.sha256("301:500"), json);
        when(idempotencyRecordRepository.findByUserIdAndScopeAndIdempotencyKey(3L, "MARKET_PURCHASE", "key-1"))
            .thenReturn(Optional.of(record));

        Sample response = idempotencyService.execute(3L, "MARKET_PURCHASE", "key-1", "301:500", Sample.class,
            () -> {
                throw new AssertionError("재실행되면 안 된다");
            });

        assertThat(response).isEqualTo(stored);
        verify(idempotencyRecordRepository, never()).saveAndFlush(any());
    }

    // 같은 키로 다른 상품·가격을 보내면 저장본을 쓰지 않고 충돌로 거절한다.
    @Test
    void 같은_키의_다른_요청은_거절한다() {
        IdempotencyRecord record = IdempotencyRecord.create(
            3L, "MARKET_PURCHASE", "key-1", IdempotencyService.sha256("301:500"), "{\"orderId\":7,\"spentPoints\":500}");
        when(idempotencyRecordRepository.findByUserIdAndScopeAndIdempotencyKey(3L, "MARKET_PURCHASE", "key-1"))
            .thenReturn(Optional.of(record));

        assertThatThrownBy(() -> idempotencyService.execute(3L, "MARKET_PURCHASE", "key-1", "301:600", Sample.class,
            () -> new Sample(8L, 600)))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
    }

    // 같은 키가 겹쳐 기록 저장이 유일성 제약에 걸리면 409로 바꾼다.
    @Test
    void 기록_저장이_충돌하면_거절한다() {
        when(idempotencyRecordRepository.findByUserIdAndScopeAndIdempotencyKey(3L, "MARKET_PURCHASE", "key-1"))
            .thenReturn(Optional.empty());
        when(idempotencyRecordRepository.saveAndFlush(any()))
            .thenThrow(new DataIntegrityViolationException("uk_idempotency_user_scope_key"));

        assertThatThrownBy(() -> idempotencyService.execute(3L, "MARKET_PURCHASE", "key-1", "301:500", Sample.class,
            () -> new Sample(7L, 500)))
            .isInstanceOf(BusinessException.class)
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
    }

    private record Sample(long orderId, long spentPoints) {
    }
}
