package com.netakiryosuke.core.support;

import com.netakiryosuke.core.infrastructure.dao.SaleDocumentDao;
import com.netakiryosuke.core.infrastructure.dao.ReturnDocumentDao;
import com.netakiryosuke.core.infrastructure.repository.JdbcSaleDocumentRepository;
import com.netakiryosuke.core.infrastructure.repository.JdbcReturnDocumentRepository;
import javax.sql.DataSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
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
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        ProxyFactory proxyFactory = new ProxyFactory(new JdbcSaleDocumentRepository(new SaleDocumentDao(jdbcClient)));
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        repository = (JdbcSaleDocumentRepository) proxyFactory.getProxy();
        ProxyFactory returnProxy = new ProxyFactory(new JdbcReturnDocumentRepository(new ReturnDocumentDao(jdbcClient)));
        returnProxy.setProxyTargetClass(true);
        returnProxy.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        returnRepository = (JdbcReturnDocumentRepository) returnProxy.getProxy();
        transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }
}
