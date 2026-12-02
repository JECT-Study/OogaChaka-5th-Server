package com.ject.oogachaka.global.idempotency;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * 같은 멱등 키의 재시도는 저장된 최초 응답을 돌려주고, 키가 같은데 요청 내용이 다르면 409를 던진다.
 * 동시에 같은 키가 들어오면 유일성 제약으로 한 건만 커밋되고 나머지는 409다. 그 경우 같은 키로 다시 호출하면 저장된 응답을 받는다.
 * 보관 기간은 아직 정하지 않아 기록을 지우지 않는다.
 */
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public <T> T execute(Long userId, String scope, String idempotencyKey, String fingerprint,
                         Class<T> responseType, Supplier<T> action) {
        String requestHash = sha256(fingerprint);
        IdempotencyRecord existing = idempotencyRecordRepository
            .findByUserIdAndScopeAndIdempotencyKey(userId, scope, idempotencyKey)
            .orElse(null);
        if (existing != null) {
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
            }
            return read(existing.getResponseBody(), responseType);
        }

        T result = action.get();
        try {
            idempotencyRecordRepository.saveAndFlush(IdempotencyRecord.create(
                userId, scope, idempotencyKey, requestHash, write(result)));
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        return result;
    }

    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256를 사용할 수 없습니다.", exception);
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("멱등 응답을 저장하지 못했습니다.", exception);
        }
    }

    private <T> T read(String json, Class<T> responseType) {
        try {
            return objectMapper.readValue(json, responseType);
        } catch (JacksonException exception) {
            throw new IllegalStateException("저장된 멱등 응답을 읽지 못했습니다.", exception);
        }
    }
}
