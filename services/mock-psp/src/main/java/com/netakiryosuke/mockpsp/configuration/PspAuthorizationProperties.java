package com.netakiryosuke.mockpsp.configuration;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("psp.authorization")
public record PspAuthorizationProperties(@DefaultValue("7d") Duration validity) {
    public PspAuthorizationProperties {
        if (validity == null || validity.isNegative() || validity.isZero()
                || validity.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("PSP authorization validity is invalid");
        }
    }
}
