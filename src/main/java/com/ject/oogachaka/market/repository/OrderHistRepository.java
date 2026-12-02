package com.ject.oogachaka.market.repository;

import com.ject.oogachaka.market.entity.OrderHist;
import com.ject.oogachaka.market.enums.OrderStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderHistRepository extends JpaRepository<OrderHist, Long> {

    boolean existsByUserIdAndMarketProductId(Long userId, Long marketProductId);

    Page<OrderHist> findByUserIdInAndMarketProductIdIsNotNull(Collection<Long> userIds, Pageable pageable);

    Page<OrderHist> findByUserIdInAndMarketProductIdIsNotNullAndStatus(
        Collection<Long> userIds, OrderStatus status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select history from OrderHist history where history.id = :id")
    Optional<OrderHist> findByIdForUpdate(@Param("id") Long id);
}
