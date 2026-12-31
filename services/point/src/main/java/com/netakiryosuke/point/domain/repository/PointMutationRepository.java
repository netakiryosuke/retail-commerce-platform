package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointMutationRecord;

public interface PointMutationRepository {
    // 呼出側がイベントの認証・業務キー・注文順序・元配賦を検証した同一TX内で使用する。
    PointMutationRecord save(PointMutationRecord pointMutationRecord);
}
