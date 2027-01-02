package com.netakiryosuke.productmaster.application.port;

import java.util.Map;

public interface StaffTokenIntrospection {
    Map<String, Object> introspect(String accessToken);
}
