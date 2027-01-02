package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.valueobject.RefundId;

public interface RefundIdGenerator {
    RefundId generate();
}
