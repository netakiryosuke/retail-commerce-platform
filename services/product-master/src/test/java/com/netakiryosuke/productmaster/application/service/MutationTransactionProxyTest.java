package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.application.idempotency.MutationIdempotency;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.Operation;
import com.netakiryosuke.productmaster.domain.entity.Product;
import com.netakiryosuke.productmaster.domain.entity.Sku;
import com.netakiryosuke.productmaster.domain.repository.ProductRepository;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "spring.flyway.enabled=false")
class MutationTransactionProxyTest {
    private final MutationScope scope = new MutationScope("a".repeat(64), Operation.CREATE_PRODUCT, "b".repeat(64));
    @Autowired
    private MutationRecordStore mutationRecordStore;
    @Autowired
    private MutationIdempotency mutationIdempotency;
    @Autowired
    private DataSourceTransactionManager transactionManager;
    @Autowired
    private ProductApplicationService productApplicationService;
    @MockitoBean
    private DataSource dataSource;
    @MockitoBean
    private ProductRepository productRepository;

    @Test
    @DisplayName("Boot標準TMの設定と実proxyでトランザクションなしを拒否する")
    void rejectsNoTransaction() {
        // Given
        Assertions.assertThat(transactionManager.isValidateExistingTransaction()).isTrue();
        Assertions.assertThat(AopUtils.isAopProxy(mutationRecordStore)).isTrue();

        // When・Then
        Assertions.assertThatThrownBy(() -> mutationRecordStore.lookupForUpdate(scope))
                .isInstanceOf(IllegalTransactionStateException.class);
        Mockito.verifyNoInteractions(dataSource);
    }

    @Test
    @DisplayName("協働部品も書込TXなしではdigest計算前に拒否する")
    void rejectsClaimWithoutTransaction() {
        // Given
        MutationIdempotency.RequestDigest requestDigest = Mockito.mock(MutationIdempotency.RequestDigest.class);
        Clock clock = Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC);

        // When・Then
        Assertions.assertThat(AopUtils.isAopProxy(mutationIdempotency)).isTrue();
        Assertions.assertThatThrownBy(() -> mutationIdempotency.claim(scope, UUID.randomUUID(), requestDigest, clock))
                .isInstanceOf(IllegalTransactionStateException.class);
        Mockito.verifyNoInteractions(dataSource, requestDigest);
    }

    @Test
    @DisplayName("別データソースのトランザクションを商品マスタの処理権として受け入れない")
    void rejectsOtherDataSource() throws Exception {
        // Given
        DataSource otherDataSource = Mockito.mock(DataSource.class);
        Connection otherConnection = Mockito.mock(Connection.class);
        Mockito.when(otherDataSource.getConnection()).thenReturn(otherConnection);
        Mockito.when(otherConnection.getAutoCommit()).thenReturn(true);
        TransactionTemplate otherTransaction = new TransactionTemplate(new DataSourceTransactionManager(otherDataSource));
        otherTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        // When・Then
        Assertions.assertThatThrownBy(() -> otherTransaction.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Mockito.verifyNoInteractions(dataSource);
        Mockito.verify(otherConnection, Mockito.never()).prepareStatement(Mockito.anyString());
    }

    @Test
    @DisplayName("既存read-only、異なる分離レベル、未指定の分離レベルには参加しない")
    void rejectsIncompatibleTransactions() throws Exception {
        // Given
        Connection connection = Mockito.mock(Connection.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getAutoCommit()).thenReturn(true);
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        readOnly.setReadOnly(true);
        TransactionTemplate serializable = new TransactionTemplate(transactionManager);
        serializable.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        TransactionTemplate defaultIsolation = new TransactionTemplate(transactionManager);

        // When・Then
        Assertions.assertThatThrownBy(() -> readOnly.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> serializable.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Assertions.assertThatThrownBy(() -> defaultIsolation.executeWithoutResult(transaction -> mutationRecordStore.lookupForUpdate(scope)))
                .isInstanceOf(IllegalTransactionStateException.class);
        Mockito.verify(connection, Mockito.never()).prepareStatement(Mockito.anyString());
    }

    @Test
    @DisplayName("既存の商品・SKU照会は標準のread-onlyトランザクションで従来通り取得する")
    void preservesExistingReadTransactions() throws Exception {
        // Given
        Connection connection = Mockito.mock(Connection.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getAutoCommit()).thenReturn(true);
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        UUID productId = UUID.randomUUID();
        Sku sku = new Sku(UUID.randomUUID(), productId, "SKU", null, null, null, UUID.randomUUID(),
                new StandardPrice(100, StandardPriceType.INCLUSIVE), true, true, MasterStatus.ACTIVE, 0, now);
        Product product = new Product(productId, "PRODUCT", "商品", UUID.randomUUID(), UUID.randomUUID(),
                MasterStatus.ACTIVE, 0, now, List.of(sku));
        Mockito.when(productRepository.findById(productId)).thenReturn(Optional.of(product));

        // When
        Product foundProduct = productApplicationService.lookup(productId);
        Sku foundSku = productApplicationService.lookupSku(productId, sku.id());

        // Then
        Assertions.assertThat(foundProduct).isEqualTo(product);
        Assertions.assertThat(foundSku).isEqualTo(sku);
        Mockito.verify(productRepository, Mockito.times(2)).findById(productId);
        Mockito.verify(connection, Mockito.times(2)).setReadOnly(true);
        Mockito.verify(connection, Mockito.times(2)).commit();
    }
}
