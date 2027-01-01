package com.netakiryosuke.productmaster.configuration;

import com.netakiryosuke.productmaster.domain.service.SkuCostDomainService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SkuCostDomainServiceConfiguration {
    @Bean
    public SkuCostDomainService skuCostDomainService() {
        return new SkuCostDomainService();
    }
}
