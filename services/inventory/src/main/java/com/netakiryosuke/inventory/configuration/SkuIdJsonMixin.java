package com.netakiryosuke.inventory.configuration;

import com.fasterxml.jackson.annotation.JsonValue;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.util.UUID;
import org.springframework.boot.jackson.JacksonMixin;

@JacksonMixin(SkuId.class)
public abstract class SkuIdJsonMixin {
    @JsonValue
    public abstract UUID value();
}
