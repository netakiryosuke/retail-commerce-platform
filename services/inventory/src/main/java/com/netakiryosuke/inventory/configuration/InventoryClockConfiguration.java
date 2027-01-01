package com.netakiryosuke.inventory.configuration;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class InventoryClockConfiguration {
    @Bean
    Clock inventoryClock() {
        return Clock.system(ZoneId.of("Asia/Tokyo"));
    }
}
