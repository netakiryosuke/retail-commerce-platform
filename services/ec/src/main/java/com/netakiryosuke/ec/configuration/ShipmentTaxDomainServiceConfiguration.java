package com.netakiryosuke.ec.configuration;

import com.netakiryosuke.ec.domain.service.ShipmentTaxDomainService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ShipmentTaxDomainServiceConfiguration {
    @Bean
    public ShipmentTaxDomainService shipmentTaxDomainService() {
        return new ShipmentTaxDomainService();
    }
}
