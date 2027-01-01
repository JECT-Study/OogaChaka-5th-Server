package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ject.oogachaka.auth.enums.TokenType;
import com.ject.oogachaka.auth.token.JwtClaims;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.dto.MissionTimelineResponse;
import com.ject.oogachaka.mission.enums.MissionTimelineKind;
import com.ject.oogachaka.family.enums.FamilyRole;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.*;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.support.StaticApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Servlet·토큰·조회 경계를 대체한다. 실제 소켓·Spring 커밋·서버 종료 소요 시간은 통합 시험 대상이다. */
class MissionTimelineStreamServiceTest {
    private MissionTimelineStreamService service;
    private MissionConversationService conversation;
    private JwtTokenProvider tokens;
    private StaticApplicationContext applicationContext;
    private final java.util.concurrent.atomic.AtomicBoolean expired = new java.util.concurrent.atomic.AtomicBoolean();
    private final AtomicInteger lookups = new AtomicInteger();
    private final List<Endpoint> opened = java.util.Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void prepare() {
        conversation = mock(MissionConversationService.class);
        when(conversation.list(anyLong(), anyLong(), any(), anyInt())).thenAnswer(invocation -> {
            lookups.incrementAndGet();
            return new MissionTimelineResponse(List.of(), MissionConversationService.encode(10L, 0), false);
        });
        tokens = mock(JwtTokenProvider.class);
        when(tokens.validate(anyString(), eq(TokenType.ACCESS))).thenAnswer(invocation -> {
            String value = invocation.getArgument(0);
            if (value.equals("user-7") && expired.get()) throw new BusinessException(ErrorCode.AUTH_TOKEN_EXPIRED);
            long id = value.startsWith("user-") ? Long.parseLong(value.substring(5)) : 7;
            return new JwtClaims(id, "test", TokenType.ACCESS, Instant.EPOCH, Instant.MAX);
        });
        service = new MissionTimelineStreamService(conversation, tokens, JsonMapper.builder().build());
        applicationContext = new StaticApplicationContext();
        service.setApplicationContext(applicationContext);
    }

    @AfterEach
    void cleanup() { service.shutdown(); }

    // 출력 불가 상태에서 데이터를 밀어 넣지 않고 Servlet 타임아웃이 등록과 예약 작업을 해제해야 한다.
    @Test
    void 느린_출력은_비차단으로_대기하고_타임아웃에_정리한다() throws Exception {
        Endpoint endpoint = open(7);
        endpoint.listener.onTimeout(new AsyncEvent(endpoint.context));
        assertThat(endpoint.completed.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(service.activeSubscriptions()).isZero();
        assertThat(endpoint.output.bytes().length).isZero();
    }

    // 전송 오류 뒤 늦은 완료가 와도 이미 반환한 연결 수를 다시 차감하거나 새 연결을 없애지 않아야 한다.
    @Test
    void 소켓_오류와_중복완료는_새_구독을_제거하지않는다() throws Exception {
        Endpoint old = open(7);
        old.output.listener.onError(new IOException("시험 단절"));
        assertThat(old.completed.await(3, TimeUnit.SECONDS)).isTrue();
        Endpoint next = open(7);
        old.listener.onComplete(new AsyncEvent(old.context));
        assertThat(service.activeSubscriptions()).isEqualTo(1);
        assertThat(old.completions.get()).isEqualTo(1);
        assertThat(next.completions.get()).isZero();
    }

    // Servlet 제한은 이 요청에 135초로 등록해 앱의 정상 120초 종료보다 여유를 둬야 한다.
    @Test
    void SSE_요청의_컨테이너_비동기_제한은_135초다() throws Exception {
        Endpoint endpoint = open(7);
        verify(endpoint.context).setTimeout(135_000L);
        verify(endpoint.context, never()).setTimeout(120_000L);
    }

    // 열린 연결에서 토큰 검증이 만료로 바뀌면 출력이 대기 중이어도 정리해야 한다.
    @Test
    void 열린_연결의_토큰만료도_자원을_정리한다() throws Exception {
        Endpoint endpoint = open(7);
        expired.set(true);
        endpoint.output.listener.onWritePossible();
        assertThat(endpoint.completed.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(service.activeSubscriptions()).isZero();
    }

    // 네 번째 유효 연결은 같은 사용자의 가장 오래된 한 연결만 교체해야 한다.
    @Test
    void 같은_사용자의_가장_오래된_구독만_교체한다() throws Exception {
        Endpoint oldest = open(7), second = open(7), third = open(7), other = open(8);
        Endpoint newest = open(7);
        assertThat(oldest.completed.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(service.activeSubscriptions()).isEqualTo(4);
        assertThat(second.completions.get() + third.completions.get() + other.completions.get() + newest.completions.get()).isZero();
        oldest.listener.onTimeout(new AsyncEvent(oldest.context));
        oldest.listener.onComplete(new AsyncEvent(oldest.context));
        assertThat(service.activeSubscriptions()).isEqualTo(4);
        assertThat(oldest.completions.get()).isEqualTo(1);
    }

    // 인증·미션 접근·커서 오류는 유효한 기존 세 연결을 교체하기 전에 거절해야 한다.
    @Test
    void 잘못된_재접속은_기존_구독을_닫지않는다() throws Exception {
        when(tokens.validate("invalid", TokenType.ACCESS)).thenThrow(new BusinessException(ErrorCode.AUTH_TOKEN_INVALID));
        when(conversation.list(7L, 99L, null, 1)).thenThrow(new BusinessException(ErrorCode.MISSION_NOT_FOUND));
        when(conversation.list(7L, 10L, "bad", 1)).thenThrow(new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER));
        open(7); open(7); open(7);
        Endpoint invalid = new Endpoint();
        assertThatThrownBy(() -> service.subscribe(7L, 10L, "Bearer invalid", null, null, invalid.request, invalid.response))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.subscribe(7L, 99L, "Bearer user-7", null, null, invalid.request, invalid.response))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.subscribe(7L, 10L, "Bearer user-7", "bad", null, invalid.request, invalid.response))
            .isInstanceOf(BusinessException.class);
        verify(invalid.request, never()).startAsync();
        assertThat(service.activeSubscriptions()).isEqualTo(3);
        for (Endpoint endpoint : opened) assertThat(endpoint.completions.get()).isZero();
    }

    // 동시 재접속을 직렬화해 세 연결만 남기고, 늦은 이전 종료 콜백에도 그 세 연결을 보존해야 한다.
    @Test
    void 동시_재접속과_늦은_종료에도_사용자_한도를_보존한다() throws Exception {
        var executor = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            var gate = new java.util.concurrent.CyclicBarrier(8);
            var jobs = new ArrayList<java.util.concurrent.Future<Endpoint>>();
            for (int index = 0; index < 8; index++) jobs.add(executor.submit(() -> { gate.await(3, TimeUnit.SECONDS); return open(7); }));
            for (var job : jobs) job.get(5, TimeUnit.SECONDS);
            assertThat(service.activeSubscriptions()).isEqualTo(3);
            await(() -> opened.stream().filter(item -> item.completions.get() == 1).count() == 5);
            for (Endpoint endpoint : opened) if (endpoint.completions.get() == 1) endpoint.listener.onComplete(new AsyncEvent(endpoint.context));
            assertThat(service.activeSubscriptions()).isEqualTo(3);
        } finally { executor.shutdownNow(); }
    }

    // 전체 한도가 찼을 때 다른 사용자의 자리를 빼앗지 않고 자기 자리의 교체만 허용해야 한다.
    @Test
    void 전체_한도는_다른_사용자의_구독을_보호한다() throws Exception {
        open(7); open(7); open(7);
        for (long user = 8; user < 69; user++) open(user);
        assertThat(service.activeSubscriptions()).isEqualTo(64);
        assertThatThrownBy(() -> open(999)).isInstanceOf(BusinessException.class);
        open(7);
        assertThat(service.activeSubscriptions()).isEqualTo(64);
        for (int index = 3; index < 64; index++) assertThat(opened.get(index).completions.get()).isZero();
    }

    // 종료 이벤트에서 구독을 먼저 닫고, 자격 검사 중이던 등록도 그 뒤에는 허용하지 않아야 한다.
    @Test
    void 종료_시작과_구독등록의_경합에서_연결을_남기지않는다() throws Exception {
        Endpoint pending = new Endpoint();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        when(conversation.list(7L, 99L, null, 1)).thenAnswer(invocation -> {
            entered.countDown(); assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return new MissionTimelineResponse(List.of(), MissionConversationService.encode(99L, 0), false);
        });
        Endpoint old = open(7);
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var registration = executor.submit(() -> { assertThatThrownBy(() -> service.subscribe(7L, 99L, "Bearer user-7", null, null,
                pending.request, pending.response)).isInstanceOf(BusinessException.class); });
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            service.contextClosing(new ContextClosedEvent(applicationContext));
            assertThat(old.completed.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(service.activeSubscriptions()).isZero();
            release.countDown(); registration.get(3, TimeUnit.SECONDS);
            verify(pending.request, never()).startAsync();
            assertThatThrownBy(() -> open(7)).isInstanceOf(BusinessException.class);
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    // 마지막 write 뒤 준비가 꺼지면 flush를 보류하고, 재개 시 큰 프레임을 중복·잘림 없이 이어 써야 한다.
    @Test
    void 부분_전송과_flush_대기는_같은_큰_프레임을_한번만_완성한다() throws Exception {
        var item = provideLargeItem();
        Endpoint endpoint = open(7);
        endpoint.output.allow(1); endpoint.output.listener.onWritePossible();
        await(() -> endpoint.output.bytes().length > 0);
        assertThat(endpoint.output.flushes.get()).isZero();
        assertThat(endpoint.completions.get()).isZero();
        int headerLength = endpoint.output.bytes().length;
        endpoint.output.allow(1); endpoint.output.listener.onWritePossible();
        await(() -> endpoint.output.bytes().length > headerLength);
        assertThat(endpoint.completions.get()).isZero();
        endpoint.output.allow(100); endpoint.output.listener.onWritePossible();
        await(() -> endpoint.output.text().contains("data: ") && endpoint.output.text().endsWith("\n\n") && endpoint.output.flushes.get() >= 2);
        String output = endpoint.output.text();
        assertThat(output.split("event: timeline", -1)).hasSize(2);
        String body = output.lines().filter(line -> line.startsWith("data: ")).findFirst().orElseThrow().substring(6);
        assertThat(JsonMapper.builder().build().readTree(body).path("data").path("imageUrl").asText()).isEqualTo(item.imageUrl());
        assertThat(endpoint.completions.get()).isZero();
    }

    // 프레임은 생성 시점부터 10초가 지나면 연결 전체의 수명을 기다리지 않고 종료돼야 한다.
    @Test
    void 프레임_생성_기한에_연결을_정리한다() throws Exception {
        Endpoint endpoint = open(7);
        assertThat(endpoint.completed.await(12, TimeUnit.SECONDS)).isTrue();
        assertThat(service.activeSubscriptions()).isZero();
        assertThat(endpoint.output.bytes().length).isZero();
    }

    // 정상 출력이 끝난 연결의 교체 알림은 이유와 자동 재연결 금지를 포함하고 커서를 만들지 않아야 한다.
    @Test
    void 교체_종료_알림은_재연결_금지와_정확한_내용을_전달한다() throws Exception {
        Endpoint oldest = open(7);
        oldest.output.allow(100); oldest.output.listener.onWritePossible();
        await(() -> oldest.output.flushes.get() >= 1 && lookups.get() >= 3);
        open(7); open(7); Endpoint newest = open(7);
        assertThat(oldest.completed.await(3, TimeUnit.SECONDS)).isTrue();
        String ending = oldest.output.text().substring(oldest.output.text().indexOf("event: stream-end"));
        assertThat(ending).doesNotContain("id:").endsWith("\n\n");
        String body = ending.lines().filter(line -> line.startsWith("data: ")).findFirst().orElseThrow().substring(6);
        var notification = JsonMapper.builder().build().readTree(body);
        assertThat(notification.path("reason").asText()).isEqualTo("replaced");
        assertThat(notification.path("reconnect").asBoolean()).isFalse();
        oldest.listener.onComplete(new AsyncEvent(oldest.context));
        assertThat(oldest.completions.get()).isEqualTo(1);
        assertThat(newest.completions.get()).isZero();
        assertThat(service.activeSubscriptions()).isEqualTo(3);
    }

    // 본문 일부를 쓰는 동안 교체·타임아웃·오류가 겹쳐도 전송 주체만 한 번 완료하고 다음 등록은 남아야 한다.
    @Test
    void 부분_쓰기_중_교체와_오류는_전송_주체가_한번만_종료한다() throws Exception {
        provideLargeItem();
        Endpoint oldest = new Endpoint(); oldest.output.allow(100); oldest.output.blockWriteNumber = 2;
        register(oldest, 7);
        try {
            assertThat(oldest.output.entered.await(3, TimeUnit.SECONDS)).isTrue();
            open(7); open(7); Endpoint newest = open(7);
            oldest.listener.onTimeout(new AsyncEvent(oldest.context));
            oldest.output.listener.onError(new IOException("시험 단절"));
            assertThat(oldest.completions.get()).isZero();
            assertThat(service.activeSubscriptions()).isEqualTo(3);
            assertThat(service.allocatedSubscriptions()).isEqualTo(4);
            oldest.output.release.countDown();
            assertThat(oldest.completed.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(oldest.completingThread.get()).isEqualTo(oldest.output.writingThread.get());
            assertThat(oldest.output.text()).doesNotContain("event: stream-end");
            oldest.listener.onComplete(new AsyncEvent(oldest.context));
            oldest.listener.onTimeout(new AsyncEvent(oldest.context));
            assertThat(oldest.completions.get()).isEqualTo(1);
            assertThat(newest.completions.get()).isZero();
            assertThat(service.activeSubscriptions()).isEqualTo(3);
            assertThat(service.allocatedSubscriptions()).isEqualTo(3);
        } finally { oldest.output.release.countDown(); }
    }

    // flush가 진행 중인 응답을 다른 스레드가 완료하지 않고 그 flush를 맡은 주체가 끝내야 한다.
    @Test
    void flush_중_교체도_동일_전송_주체가_정리한다() throws Exception {
        Endpoint oldest = new Endpoint(); oldest.output.allow(100); oldest.output.blockFlush = true;
        register(oldest, 7);
        try {
            assertThat(oldest.output.entered.await(3, TimeUnit.SECONDS)).isTrue();
            open(7); open(7); open(7);
            assertThat(oldest.completions.get()).isZero();
            oldest.output.release.countDown();
            assertThat(oldest.completed.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(oldest.completingThread.get()).isEqualTo(oldest.output.writingThread.get());
            assertThat(oldest.completions.get()).isEqualTo(1);
            assertThat(service.activeSubscriptions()).isEqualTo(3);
            assertThat(service.allocatedSubscriptions()).isEqualTo(3);
        } finally { oldest.output.release.countDown(); }
    }

    // 자식이나 무관한 컨텍스트의 종료는 자기 구독을 멈추지 않고 자기 컨텍스트의 종료만 처리해야 한다.
    @Test
    void 자기_애플리케이션_컨텍스트의_종료만_처리한다() throws Exception {
        Endpoint endpoint = open(7);
        var child = new StaticApplicationContext(applicationContext);
        var foreign = new StaticApplicationContext();
        service.contextClosing(new ContextClosedEvent(child));
        service.contextClosing(new ContextClosedEvent(foreign));
        assertThat(endpoint.completions.get()).isZero();
        assertThat(service.activeSubscriptions()).isEqualTo(1);
        service.contextClosing(new ContextClosedEvent(applicationContext));
        assertThat(endpoint.completed.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(service.activeSubscriptions()).isZero();
        assertThat(service.allocatedSubscriptions()).isZero();
    }

    // 생성 후 8초에 조금 전송해도 프레임의 10초 기한이 마지막 진척 시점으로 연장되지 않아야 한다.
    @Test
    void 늦은_출력_진척은_프레임_생성_기한을_연장하지않는다() throws Exception {
        Endpoint endpoint = open(7);
        var timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        try {
            var resumed = timer.schedule(() -> {
                endpoint.output.allow(1);
                try { endpoint.output.listener.onWritePossible(); }
                catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
            }, 8, TimeUnit.SECONDS);
            resumed.get(9, TimeUnit.SECONDS);
            await(() -> endpoint.output.bytes().length > 0);
            assertThat(endpoint.completed.await(4, TimeUnit.SECONDS)).isTrue();
            assertThat(endpoint.output.flushes.get()).isZero();
            assertThat(service.activeSubscriptions()).isZero();
        } finally { timer.shutdownNow(); }
    }

    // 서버 종료와 출력이 경합해도 응답 쓰기와 완료가 서로 다른 주체에서 겹치지 않아야 한다.
    @Test
    void 서버_종료와_쓰기_경합은_전송_주체에서_자원을_반환한다() throws Exception {
        Endpoint endpoint = new Endpoint(); endpoint.output.allow(100); endpoint.output.blockWriteNumber = 1;
        register(endpoint, 7);
        try {
            assertThat(endpoint.output.entered.await(3, TimeUnit.SECONDS)).isTrue();
            service.contextClosing(new ContextClosedEvent(applicationContext));
            assertThat(endpoint.completed.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(endpoint.completingThread.get()).isEqualTo(endpoint.output.writingThread.get());
            assertThat(endpoint.completions.get()).isEqualTo(1);
            assertThat(service.activeSubscriptions()).isZero();
            assertThat(service.allocatedSubscriptions()).isZero();
        } finally { endpoint.output.release.countDown(); }
    }

    // 컨테이너가 먼저 완료를 알리면 진행 중인 주체의 정리만 기다리고 complete를 다시 부르지 않아야 한다.
    @Test
    void 전송_중_컨테이너의_완료_콜백은_응답을_다시_완료하지않는다() throws Exception {
        Endpoint endpoint = new Endpoint(); endpoint.output.allow(100); endpoint.output.blockWriteNumber = 1;
        register(endpoint, 7);
        try {
            assertThat(endpoint.output.entered.await(3, TimeUnit.SECONDS)).isTrue();
            endpoint.listener.onComplete(new AsyncEvent(endpoint.context));
            assertThat(endpoint.completions.get()).isZero();
            assertThat(service.allocatedSubscriptions()).isEqualTo(1);
            endpoint.output.release.countDown();
            await(() -> service.allocatedSubscriptions() == 0);
            endpoint.listener.onComplete(new AsyncEvent(endpoint.context));
            assertThat(endpoint.completions.get()).isZero();
            assertThat(service.activeSubscriptions()).isZero();
        } finally { endpoint.output.release.countDown(); }
    }

    private MissionTimelineItem provideLargeItem() {
        var item = new MissionTimelineItem(1L, 10L, 1, MissionTimelineKind.HISTORY, 7L, FamilyRole.PARENT,
            OffsetDateTime.parse("2026-01-01T00:00:00Z"), "인증", null, 1L,
            com.ject.oogachaka.mission.enums.MissionActionType.COMPLETION_REQUESTED,
            "https://example.test/" + "📷".repeat(2000), "보호자");
        when(conversation.list(anyLong(), anyLong(), any(), anyInt())).thenAnswer(invocation -> {
            String cursor = invocation.getArgument(2);
            return new MissionTimelineResponse(cursor == null ? List.of(item) : List.of(), MissionConversationService.encode(10L, 1), false);
        });
        return item;
    }

    private Endpoint open(long user) throws Exception {
        Endpoint endpoint = new Endpoint(); register(endpoint, user);
        return endpoint;
    }
    private void register(Endpoint endpoint, long user) throws Exception {
        opened.add(endpoint);
        service.subscribe(user, 10L, "Bearer user-" + user, null, null, endpoint.request, endpoint.response);
    }
    private void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
        assertThat(condition.getAsBoolean()).isTrue();
    }
    private static final class Endpoint {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final AsyncContext context = mock(AsyncContext.class);
        final WaitingOutput output = new WaitingOutput();
        final CountDownLatch completed = new CountDownLatch(1);
        final AtomicInteger completions = new AtomicInteger();
        final java.util.concurrent.atomic.AtomicLong completingThread = new java.util.concurrent.atomic.AtomicLong();
        AsyncListener listener;
        Endpoint() throws Exception {
            when(request.getParameterMap()).thenReturn(Map.of()); when(request.startAsync()).thenReturn(context);
            when(response.getOutputStream()).thenReturn(output);
            doAnswer(invocation -> { listener = invocation.getArgument(0); return null; }).when(context).addListener(any(AsyncListener.class));
            doAnswer(invocation -> { completingThread.set(Thread.currentThread().getId()); completions.incrementAndGet(); completed.countDown(); return null; }).when(context).complete();
        }
    }
    private static final class WaitingOutput extends ServletOutputStream {
        volatile WriteListener listener;
        private boolean ready; private int credits;
        private int writeCount;
        volatile int blockWriteNumber;
        volatile boolean blockFlush;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicLong writingThread = new java.util.concurrent.atomic.AtomicLong();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final AtomicInteger flushes = new AtomicInteger();
        synchronized void allow(int count) { credits = count; ready = true; }
        synchronized byte[] bytes() { return bytes.toByteArray(); }
        synchronized String text() { return bytes.toString(java.nio.charset.StandardCharsets.UTF_8); }
        @Override public synchronized boolean isReady() { return ready; }
        @Override public void setWriteListener(WriteListener listener) { this.listener = listener; }
        @Override public synchronized void write(int value) throws IOException { write(new byte[]{(byte) value}, 0, 1); }
        @Override public synchronized void write(byte[] data, int offset, int length) {
            if (!ready) throw new IllegalStateException("준비 전 write");
            writingThread.set(Thread.currentThread().getId());
            if (++writeCount == blockWriteNumber) pause();
            bytes.write(data, offset, length); if (--credits == 0) ready = false;
        }
        private void pause() {
            entered.countDown();
            try {
                if (!release.await(6, TimeUnit.SECONDS)) throw new IllegalStateException("시험 출력 재개 시간 초과");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("시험 출력 중단", interrupted);
            }
        }
        @Override public synchronized void flush() {
            if (!ready) throw new IllegalStateException("준비 전 flush");
            writingThread.set(Thread.currentThread().getId());
            if (blockFlush) pause();
            flushes.incrementAndGet();
        }
    }
}
