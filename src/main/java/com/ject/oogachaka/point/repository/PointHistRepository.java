package com.ject.oogachaka.point.repository;

import com.ject.oogachaka.point.entity.PointHist;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface PointHistRepository extends JpaRepository<PointHist, Long>, JpaSpecificationExecutor<PointHist> {
}
