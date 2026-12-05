package com.ject.oogachaka.global.idempotency;

import com.ject.oogachaka.global.entity.BaseCreatedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 같은 사용자·범위·멱등 키의 최초 성공 응답. 구매 재시도가 이 값을 다시 반환한다. */
@Getter
@Entity
@Table(name = "idempotency_record", uniqueConstraints = @UniqueConstraint(
    name = "uk_idempotency_user_scope_key",
    columnNames = {"user_id", "scope", "idempotency_key"}))
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class IdempotencyRecord extends BaseCreatedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, length = 64)
    private String scope;

    @Column(nullable = false, length = 64)
    private String idempotencyKey;

    @Column(nullable = false, length = 64)
    private String requestHash;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String responseBody;

    public static IdempotencyRecord create(Long userId, String scope, String idempotencyKey,
                                            String requestHash, String responseBody) {
        return IdempotencyRecord.builder()
            .userId(userId)
            .scope(scope)
            .idempotencyKey(idempotencyKey)
            .requestHash(requestHash)
            .responseBody(responseBody)
            .build();
    }
}
