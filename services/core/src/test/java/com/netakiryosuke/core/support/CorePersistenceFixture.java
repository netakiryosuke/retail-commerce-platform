package com.netakiryosuke.core.support;

import com.netakiryosuke.core.infrastructure.repository.JdbcSaleDocumentRepository;
import com.netakiryosuke.core.infrastructure.repository.JdbcReturnDocumentRepository;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class CorePersistenceFixture {
    public final JdbcClient jdbcClient;
    public final JdbcSaleDocumentRepository repository;
    public final JdbcReturnDocumentRepository returnRepository;
    public final TransactionTemplate transactionTemplate;

    public CorePersistenceFixture(String marker) {
        DataSource dataSource = GuardedCoreFixtureDataSource.create(System.getenv("CORE_JDBC_TEST_URL"),
                System.getenv("CORE_JDBC_TEST_USER"), System.getenv("CORE_JDBC_TEST_PASSWORD"), marker);
        jdbcClient = JdbcClient.create(dataSource);
        repository = new JdbcSaleDocumentRepository(dataSource);
        returnRepository = new JdbcReturnDocumentRepository(dataSource, repository);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }
}
