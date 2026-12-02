package com.ject.oogachaka.point.repository;

import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointHistoryType;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/** 본인 이력만, 기간은 from 이상 to 미만이다. */
public final class PointHistSpecifications {

    private PointHistSpecifications() {
    }

    public static Specification<PointHist> history(Long userId, PointHistoryType type,
                                                    LocalDateTime fromInclusive, LocalDateTime toExclusive) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("userId"), userId));
            if (type == PointHistoryType.EARN) {
                predicates.add(cb.greaterThan(root.get("amount"), 0L));
            } else if (type == PointHistoryType.SPEND) {
                predicates.add(cb.lessThan(root.get("amount"), 0L));
            }
            if (fromInclusive != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), fromInclusive));
            }
            if (toExclusive != null) {
                predicates.add(cb.lessThan(root.get("createdAt"), toExclusive));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
