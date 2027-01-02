package com.netakiryosuke.productmaster.configuration;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ProductClockConfiguration {
    @Bean
    public Clock productClock() {
        return Clock.system(ZoneId.of("Asia/Tokyo"));
    }
}
