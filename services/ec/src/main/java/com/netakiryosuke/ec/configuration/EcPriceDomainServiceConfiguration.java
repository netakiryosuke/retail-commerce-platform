package com.netakiryosuke.ec.configuration;

import com.netakiryosuke.ec.domain.service.EcPriceDomainService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class EcPriceDomainServiceConfiguration {
    @Bean
    public EcPriceDomainService ecPriceDomainService() {
        return new EcPriceDomainService();
    }
}
