package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import java.time.Instant;

public interface AuthorizationPersistencePort {
    // 与信・確認消費・操作履歴を単一TXで保存し、個々のRepositoryによる部分受付を防ぐ。
    void insert(AuthorizationAcceptance acceptance, PspOperation authorizationOperation);

    void update(Authorization authorization, long expectedVersion, Instant observedAt);

    void update(Authorization authorization, long expectedVersion, Instant observedAt, PspOperation newOperation);
}
