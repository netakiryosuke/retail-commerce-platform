package com.netakiryosuke.core.domain.repository;

import com.netakiryosuke.core.domain.entity.ReturnDocument;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReturnDocumentRepository {
    Optional<ReturnDocument> findById(UUID id);
    Optional<ReturnDocument> findByOrderIdAndSourceReturnId(UUID orderId, UUID sourceReturnId);
    /**
     * 同じ変更トランザクションで元売上明細をロックし、既済返品を注文sequence順に取得する。
     * 呼出元はそのトランザクション内で元売上取得、Domain検証、保存を完了する。
     */
    List<ReturnDocument> findBySaleDocumentIdForUpdate(UUID saleDocumentId);

    /**
     * 元売上行のロック下で既済返品を含めDomain検証済みの伝票を、同じ変更トランザクションで保存する。
     */
    ReturnDocument save(ReturnDocument document);
}
