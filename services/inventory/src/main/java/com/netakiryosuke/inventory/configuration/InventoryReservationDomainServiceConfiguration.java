package com.netakiryosuke.inventory.configuration;

import com.netakiryosuke.inventory.domain.service.InventoryReservationDomainService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class InventoryReservationDomainServiceConfiguration {
    @Bean
    public InventoryReservationDomainService inventoryReservationDomainService() {
        return new InventoryReservationDomainService();
    }
}
