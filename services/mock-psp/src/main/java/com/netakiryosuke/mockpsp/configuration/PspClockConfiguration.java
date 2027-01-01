package com.netakiryosuke.mockpsp.configuration;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PspClockConfiguration {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
