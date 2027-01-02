package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;

public interface CaptureIdGenerator {
    CaptureId generate();
}
