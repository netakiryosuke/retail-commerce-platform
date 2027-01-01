package com.netakiryosuke.point.support;

import com.netakiryosuke.point.domain.repository.PointAccountRepository;
import com.netakiryosuke.point.domain.repository.PointMutationRepository;
import com.netakiryosuke.point.infrastructure.dao.JdbcPointAccountDao;
import com.netakiryosuke.point.infrastructure.dao.PointMutationDao;
import com.netakiryosuke.point.infrastructure.repository.JdbcPointAccountRepository;
import com.netakiryosuke.point.infrastructure.repository.JdbcPointMutationRepository;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

public final class PointPersistenceFixture {
    public final JdbcClient jdbcClient;
    public final PointAccountRepository accountRepository;
    public final PointMutationRepository mutationRepository;
    public final TransactionTemplate transactionTemplate;

    public PointPersistenceFixture() {
        this(System.getenv("POINT_JDBC_TEST_MARKER"));
    }

    public PointPersistenceFixture(String marker) {
        String url = System.getenv("POINT_JDBC_TEST_URL");
        String user = System.getenv("POINT_JDBC_TEST_USER");
        String password = System.getenv("POINT_JDBC_TEST_PASSWORD");
        DataSource dataSource = GuardedPointFixtureDataSource.create(url, user, password, marker);
        jdbcClient = JdbcClient.create(dataSource);
        if (!Objects.equals(jdbcClient.sql("SELECT 1").query(Integer.class).single(), 1)) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not verified");
        }
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        accountRepository = (PointAccountRepository) transactionalProxy(
                new JdbcPointAccountRepository(jdbcClient, new JdbcPointAccountDao(jdbcClient)), transactionManager);
        mutationRepository = (PointMutationRepository) transactionalProxy(
                new JdbcPointMutationRepository(new PointMutationDao(jdbcClient), accountRepository), transactionManager);
        transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }

    private static Object transactionalProxy(Object target, DataSourceTransactionManager transactionManager) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        TransactionInterceptor interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactionManager);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxyFactory.addAdvice(interceptor);
        return proxyFactory.getProxy();
    }
}
