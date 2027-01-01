package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointMutationRecord;

public interface PointMutationRepository {
    PointMutationRecord save(PointMutationRecord pointMutationRecord);
}
