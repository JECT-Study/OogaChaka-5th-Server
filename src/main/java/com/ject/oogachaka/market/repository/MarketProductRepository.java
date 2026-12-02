package com.ject.oogachaka.market.repository;

import com.ject.oogachaka.market.entity.MarketProduct;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MarketProductRepository extends JpaRepository<MarketProduct, Long> {

    long countByFamilyIdAndActiveTrue(Long familyId);

    Page<MarketProduct> findByFamilyIdAndActive(Long familyId, boolean active, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select product from MarketProduct product where product.id = :id")
    Optional<MarketProduct> findByIdForUpdate(@Param("id") Long id);
}
