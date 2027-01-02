package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;

public interface AuthorizationIdGenerator {
    AuthorizationId generate();
}
