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

    /**
     * 판매 중 상품 수. 상한 검사는 READ COMMITTED 트랜잭션에서 가족 행을 잠근 뒤 호출한다.
     * 등록·재활성화가 가족 잠금으로 직렬화되고 일반 조회가 최신 커밋을 보므로 잠금 조회가 필요 없다.
     * REPEATABLE READ에서 잠금 조회로 세면 가족 인덱스의 간격까지 잠겨 다른 가족의 등록 INSERT와 데드락이 난다.
     */
    long countByFamilyIdAndActiveTrue(Long familyId);

    Page<MarketProduct> findByFamilyIdAndActive(Long familyId, boolean active, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select product from MarketProduct product where product.id = :id")
    Optional<MarketProduct> findByIdForUpdate(@Param("id") Long id);
}
