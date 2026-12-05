package com.ject.oogachaka.market.repository;

import com.ject.oogachaka.market.entity.OrderHist;
import com.ject.oogachaka.market.enums.OrderStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderHistRepository extends JpaRepository<OrderHist, Long> {

    /**
     * 사용자 행을 잠근 뒤 호출한다. 잠금 조회라 먼저 커밋된 구매를 스냅샷이 가리지 않는다.
     * 구매는 READ COMMITTED라 사용자 인덱스로 훑은 행 중 조건에 맞지 않는 행의 잠금은 바로 풀리고 간격 잠금도 걸리지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select history from OrderHist history
        where history.userId = :userId and history.marketProductId = :marketProductId
        """)
    List<OrderHist> findByUserIdAndMarketProductIdForUpdate(@Param("userId") Long userId,
                                                            @Param("marketProductId") Long marketProductId);

    Page<OrderHist> findByUserIdInAndMarketProductIdIsNotNull(Collection<Long> userIds, Pageable pageable);

    Page<OrderHist> findByUserIdInAndMarketProductIdIsNotNullAndStatus(
        Collection<Long> userIds, OrderStatus status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select history from OrderHist history where history.id = :id")
    Optional<OrderHist> findByIdForUpdate(@Param("id") Long id);
}
