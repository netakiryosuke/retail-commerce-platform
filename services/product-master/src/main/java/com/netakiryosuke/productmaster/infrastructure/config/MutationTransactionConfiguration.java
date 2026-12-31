package com.netakiryosuke.productmaster.infrastructure.config;

import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

@Configuration(proxyBeanMethods = false)
public class MutationTransactionConfiguration {
    @Bean
    public TransactionManagerCustomizer<DataSourceTransactionManager> validateExistingTransaction() {
        return transactionManager -> transactionManager.setValidateExistingTransaction(true);
    }
}
