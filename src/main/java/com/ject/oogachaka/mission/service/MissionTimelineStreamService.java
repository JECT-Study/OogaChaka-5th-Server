package com.ject.oogachaka.mission.service;

import com.ject.oogachaka.auth.enums.TokenType;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** 커밋된 타임라인을 짧게 조회하고 비차단 출력한다. 대기 중에는 DB 연결이나 잠금을 보유하지 않는다. */
@Service
public class MissionTimelineStreamService implements ApplicationContextAware {

    private static final int MAX_CONNECTIONS = 64;
    private static final int MAX_USER_CONNECTIONS = 3;
    private static final long STREAM_MILLIS = 120_000;
    private static final long ASYNC_TIMEOUT_MILLIS = 135_000;
    private static final long WRITE_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final long HEARTBEAT_NANOS = TimeUnit.SECONDS.toNanos(15);
    private final MissionConversationService conversation;
    private final JwtTokenProvider tokens;
    private final ObjectMapper json;
    private final ScheduledThreadPoolExecutor workers;
    private final Map<Long, Subscription> subscriptions = new HashMap<>();
    private final Map<Long, Subscription> allocatedSubscriptions = new HashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private volatile ApplicationContext applicationContext;
    private boolean stopping;

    public MissionTimelineStreamService(MissionConversationService conversation, JwtTokenProvider tokens, ObjectMapper json) {
        this.conversation = conversation;
        this.tokens = tokens;
        this.json = json;
        workers = new ScheduledThreadPoolExecutor(4, task -> {
            Thread thread = new Thread(task, "mission-timeline-stream");
            thread.setDaemon(true);
            return thread;
        });
        workers.setRemoveOnCancelPolicy(true);
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) {
        this.applicationContext = java.util.Objects.requireNonNull(applicationContext);
    }

    public void subscribe(Long userId, Long missionId, String authorization, String cursor, String lastEventId,
                          HttpServletRequest request, HttpServletResponse response) throws IOException {
        synchronized (subscriptions) {
            if (stopping) throw new BusinessException(ErrorCode.CONFLICT);
        }
        validateToken(userId, authorization);
        // 쿼리·재개 헤더보다 미션 접근 자격을 먼저 확인한다.
        conversation.list(userId, missionId, null, 1);
        if (request.getParameterMap().keySet().stream().anyMatch(key -> !key.equals("cursor"))) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
        if (cursor != null && lastEventId != null && !cursor.equals(lastEventId)) {
            throw new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER);
        }
        String resume = lastEventId == null ? cursor : lastEventId;
        // 검사와 연결 등록 사이에 커밋된 항목도 이 커서 뒤에서 다시 읽으므로 놓치지 않는다.
        if (resume != null) conversation.list(userId, missionId, resume, 1);
        synchronized (subscriptions) {
            var mine = subscriptions.values().stream().filter(item -> item.userId.equals(userId)).toList();
            Subscription oldest = mine.size() >= MAX_USER_CONNECTIONS
                ? mine.stream().min(java.util.Comparator.comparingLong((Subscription item) -> item.id)).orElseThrow() : null;
            if (stopping || subscriptions.size() - (oldest == null ? 0 : 1) >= MAX_CONNECTIONS) {
                throw new BusinessException(ErrorCode.CONFLICT);
            }
            validateToken(userId, authorization);
            response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("X-Accel-Buffering", "no");
            ServletOutputStream output = response.getOutputStream();
            AsyncContext context = request.startAsync();
            Subscription subscription = new Subscription(ids.incrementAndGet(), userId, missionId,
                authorization, resume, context, output);
            allocatedSubscriptions.put(subscription.id, subscription);
            try {
                context.setTimeout(ASYNC_TIMEOUT_MILLIS);
                context.addListener(subscription);
                if (subscription.isClosing()) return;
                // 입력과 Servlet 준비에 성공한 뒤에만 같은 사용자의 가장 오래된 연결을 교체한다.
                if (oldest != null) {
                    subscriptions.remove(oldest.id, oldest);
                    oldest.requestClose(EndReason.REPLACED);
                }
                subscriptions.put(subscription.id, subscription);
                subscription.output.setWriteListener(subscription);
                if (!subscription.isClosing()) {
                    subscription.poll = workers.scheduleWithFixedDelay(subscription::drain, 0, 1, TimeUnit.SECONDS);
                    if (subscription.isClosing()) subscription.poll.cancel(false);
                }
            } catch (RuntimeException failure) {
                subscription.requestClose(EndReason.CLOSED);
                throw failure;
            }
        }
    }

    private void validateToken(Long userId, String authorization) {
        if (authorization == null || authorization.length() < 8
            || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)
            || !tokens.validate(authorization.substring(7), TokenType.ACCESS).userId().equals(userId)) {
            throw new BusinessException(ErrorCode.AUTH_TOKEN_INVALID);
        }
    }

    int activeSubscriptions() {
        synchronized (subscriptions) {
            return subscriptions.size();
        }
    }

    int allocatedSubscriptions() {
        synchronized (subscriptions) {
            return allocatedSubscriptions.size();
        }
    }

    @PreDestroy
    public void shutdown() {
        Subscription[] open;
        synchronized (subscriptions) {
            stopping = true;
            open = allocatedSubscriptions.values().toArray(Subscription[]::new);
        }
        for (Subscription subscription : open) subscription.requestClose(EndReason.CLOSED);
        workers.shutdownNow();
        try {
            workers.awaitTermination(4, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // Servlet 정상 종료 대기 전에 신규 구독을 막고 기존 비동기 연결을 완료한다.
    @EventListener(ContextClosedEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void contextClosing(ContextClosedEvent event) {
        if (event.getApplicationContext() == applicationContext) shutdown();
    }

    private enum EndReason { CLOSED, REPLACED }

    private final class Subscription implements WriteListener, AsyncListener {
        private final long id;
        private final Long userId;
        private final Long missionId;
        private final AsyncContext context;
        private final ServletOutputStream output;
        private final AtomicReference<EndReason> ending = new AtomicReference<>();
        private final AtomicBoolean finished = new AtomicBoolean();
        private final AtomicBoolean transportFailed = new AtomicBoolean();
        private final AtomicBoolean containerCompleted = new AtomicBoolean();
        private final AtomicBoolean draining = new AtomicBoolean();
        private final AtomicBoolean signalled = new AtomicBoolean();
        private final long opened = System.nanoTime();
        private volatile ScheduledFuture<?> poll;
        private volatile String authorization;
        private String cursor;
        private volatile byte[] pending;
        private String pendingCursor;
        private int offset;
        private long pendingSince;
        private long lastWrite = System.nanoTime();

        Subscription(long id, Long userId, Long missionId, String authorization, String cursor,
                     AsyncContext context, ServletOutputStream output) {
            this.id = id;
            this.userId = userId;
            this.missionId = missionId;
            this.authorization = authorization;
            this.cursor = cursor;
            this.context = context;
            this.output = output;
            frame("retry: 1000\n: connected\n\n", null);
        }

        private void frame(String content, String nextCursor) {
            pending = content.getBytes(StandardCharsets.UTF_8);
            offset = 0;
            pendingCursor = nextCursor;
            pendingSince = System.nanoTime();
        }

        void drain() {
            if (finished.get() || !draining.compareAndSet(false, true)) return;
            long turnStarted = System.nanoTime();
            try {
                for (int sent = 0; sent < 30 && !isClosing(); sent++) {
                    long now = System.nanoTime();
                    if (sent > 0 && now - turnStarted >= TimeUnit.SECONDS.toNanos(1)) return;
                    if (now - opened >= TimeUnit.MILLISECONDS.toNanos(STREAM_MILLIS)
                        || (pending != null && now - pendingSince >= WRITE_NANOS)) {
                        requestClose(EndReason.CLOSED);
                        return;
                    }
                    validateToken(userId, authorization);
                    // 빈 결과·출력 대기 중에도 자격을 재검사한다. 반환 시 트랜잭션과 잠금은 종료됐다.
                    var page = conversation.list(userId, missionId, cursor, 1);
                    if (pending != null && pendingCursor != null && offset == 0 && !page.items().isEmpty()) {
                        // 느린 연결에서 아직 한 바이트도 보내지 않은 항목은 현재 닉네임으로 다시 만든다.
                        var item = page.items().get(0);
                        String body = json.writer().without(SerializationFeature.INDENT_OUTPUT)
                            .writeValueAsString(ApiResponse.success(item));
                        pending = ("id: " + pendingCursor + "\nevent: timeline\ndata: " + body + "\n\n")
                            .getBytes(StandardCharsets.UTF_8);
                    }
                    if (pending == null) {
                        if (!page.items().isEmpty()) {
                            var item = page.items().get(0);
                            String next = MissionConversationService.encode(missionId, item.sequence());
                            String body = json.writer().without(SerializationFeature.INDENT_OUTPUT)
                                .writeValueAsString(ApiResponse.success(item));
                            frame("id: " + next + "\nevent: timeline\ndata: " + body + "\n\n", next);
                        } else if (now - lastWrite >= HEARTBEAT_NANOS) {
                            frame(": heartbeat\n\n", null);
                        } else {
                            return;
                        }
                    }
                    // 연결당 한 프레임만 보관한다. 느린 소켓을 기다리는 전용 스레드·무한 큐가 없다.
                    byte[] bytes = pending;
                    if (bytes == null) return;
                    while (!isClosing() && offset < bytes.length && output.isReady()) {
                        int count = Math.min(4096, bytes.length - offset);
                        output.write(bytes, offset, count);
                        offset += count;
                    }
                    if (isClosing() || offset < bytes.length) return;
                    // 마지막 write 뒤 준비 불가로 바뀌면 같은 프레임의 flush부터 재개한다.
                    if (!output.isReady()) return;
                    output.flush();
                    if (pendingCursor != null) cursor = pendingCursor;
                    pending = null;
                    lastWrite = System.nanoTime();
                }
            } catch (IOException | RuntimeException failure) {
                // 시작 뒤에는 민감한 상태나 본문을 오류 이벤트로 보내지 않고 연결만 닫는다.
                transportFailed.set(true);
                requestClose(EndReason.CLOSED);
            } finally {
                try {
                    if (isClosing()) finishOwned();
                } finally {
                    draining.set(false);
                    if (isClosing() && !finished.get()) finishIfIdle();
                }
            }
        }

        @Override
        public void onWritePossible() {
            if (isClosing() || !signalled.compareAndSet(false, true)) return;
            try {
                workers.execute(() -> {
                    signalled.set(false);
                    drain();
                });
            } catch (RuntimeException stoppingExecutor) {
                signalled.set(false);
                requestClose(EndReason.CLOSED);
            }
        }

        @Override public void onError(Throwable failure) {
            transportFailed.set(true);
            requestClose(EndReason.CLOSED);
        }
        @Override public void onComplete(AsyncEvent event) {
            containerCompleted.set(true);
            requestClose(EndReason.CLOSED);
        }
        @Override public void onTimeout(AsyncEvent event) {
            transportFailed.set(true);
            requestClose(EndReason.CLOSED);
        }
        @Override public void onError(AsyncEvent event) {
            transportFailed.set(true);
            requestClose(EndReason.CLOSED);
        }
        @Override public void onStartAsync(AsyncEvent event) {
            transportFailed.set(true);
            requestClose(EndReason.CLOSED);
        }

        private boolean isClosing() { return ending.get() != null; }

        private void requestClose(EndReason reason) {
            ending.compareAndSet(null, reason);
            // 전송 주체가 있으면 종료 의사만 남긴다. 그 주체가 finally에서 응답을 마무리한다.
            finishIfIdle();
        }

        private void finishIfIdle() {
            if (finished.get() || !draining.compareAndSet(false, true)) return;
            try {
                finishOwned();
            } finally {
                draining.set(false);
            }
        }

        // draining을 획득한 주체만 출력·자원 반환·complete를 수행한다.
        private void finishOwned() {
            if (!finished.compareAndSet(false, true)) return;
            if (ending.get() == EndReason.REPLACED && !transportFailed.get() && !containerCompleted.get()) {
                try {
                    if ((pending == null || offset == 0) && output.isReady()) {
                        byte[] terminal = ("event: stream-end\ndata: {\"reason\":\"replaced\",\"reconnect\":false}\n\n")
                            .getBytes(StandardCharsets.UTF_8);
                        output.write(terminal);
                        if (!transportFailed.get() && !containerCompleted.get() && output.isReady()) output.flush();
                    }
                } catch (IOException | RuntimeException disconnected) {
                    // 전달할 수 없는 종료 알림 때문에 정리를 중단하지 않는다.
                }
            }
            if (poll != null) poll.cancel(false);
            authorization = null;
            pending = null;
            synchronized (subscriptions) {
                subscriptions.remove(id, this);
                allocatedSubscriptions.remove(id, this);
            }
            if (!containerCompleted.get()) {
                try {
                    context.complete();
                } catch (RuntimeException alreadyCompleted) {
                    // 컨테이너 오류·완료와 경합해도 이 주체의 자원 반환은 한 번만 수행한다.
                }
            }
        }
    }
}
