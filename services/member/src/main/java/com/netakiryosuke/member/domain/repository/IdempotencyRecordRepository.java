package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.entity.IdempotencyRecord;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import java.util.Optional;

public interface IdempotencyRecordRepository {
    Optional<IdempotencyRecord> findById(IdempotencyRecordKey key);

    /**
     * 会員操作と同一の書込みトランザクションで成功結果を追加する。
     * 呼出側は確定まで会員行を保護するロックを保持し、登録時は認証主体のDBロックも保持する。
     * 保存時の版照合はそのロックの代替ではない。
     */
    IdempotencyRecord save(IdempotencyRecord record);
}
