package com.netakiryosuke.inventory.domain.valueobject;

import com.netakiryosuke.inventory.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AdjustmentId(
        @NotNull
        UUID value
) {
    // 新規採番は今後のApplication層でUUIDv7を使用する。復元時は過去IDの版を制限しない。
    public AdjustmentId(UUID value) {
        this.value = value;
        DomainValidator.validate(this);
    }
}
