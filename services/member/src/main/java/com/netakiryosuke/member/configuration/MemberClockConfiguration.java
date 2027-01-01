package com.netakiryosuke.member.configuration;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class MemberClockConfiguration {
    @Bean
    public Clock memberClock() {
        return Clock.system(ZoneId.of("Asia/Tokyo"));
    }
}
