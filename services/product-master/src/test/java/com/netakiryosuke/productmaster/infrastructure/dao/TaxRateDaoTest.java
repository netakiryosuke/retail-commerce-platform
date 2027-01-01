package com.netakiryosuke.productmaster.infrastructure.dao;

import com.netakiryosuke.productmaster.domain.entity.TaxRate;
import com.netakiryosuke.productmaster.domain.valueobject.SalesForm;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class TaxRateDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement =
            Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final TaxRateDao taxRateDao = new TaxRateDao(jdbcClient, Mockito.mock(DataSource.class));
    private final TaxRate stored = new TaxRate(UUID.randomUUID(), UUID.randomUUID(), SalesForm.DELIVERY,
            800, LocalDate.of(2027, 1, 1), null, 3, Instant.parse("2027-01-01T00:00:00.123456Z"));

    @Test
    @DisplayName("税率版ID指定で保存済み8属性とOPEN期間を復元する")
    void selectsById() throws SQLException {
        // Given
        ResultSet resultSet = storedRow();
        JdbcClient.MappedQuerySpec<TaxRate> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<TaxRate>>any())).thenAnswer(invocation -> {
            RowMapper<TaxRate> mapper = invocation.getArgument(0);
            TaxRate mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });

        // When
        Optional<TaxRate> result = taxRateDao.selectById(stored.id());

        // Then
        Assertions.assertThat(result).contains(stored);
        Mockito.verify(statement).param("taxRateId", stored.id());
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE id = :taxRateId"));
    }

    @Test
    @DisplayName("税分類・販売形態を束縛し全期間を安定順で取得する")
    void selectsScopedPeriods() throws SQLException {
        // Given
        ResultSet resultSet = storedRow();
        JdbcClient.MappedQuerySpec<TaxRate> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<TaxRate>>any())).thenAnswer(invocation -> {
            RowMapper<TaxRate> mapper = invocation.getArgument(0);
            TaxRate mapped = mapper.mapRow(resultSet, 0);
            Mockito.when(query.list()).thenReturn(List.of(mapped));
            return query;
        });

        // When
        List<TaxRate> result = taxRateDao.selectByTaxClassificationIdAndSalesForm(
                stored.taxClassificationId(), stored.salesForm());

        // Then
        Assertions.assertThat(result).containsExactly(stored);
        Mockito.verify(statement).param("taxClassificationId", stored.taxClassificationId());
        Mockito.verify(statement).param("salesForm", "DELIVERY");
        Mockito.verify(jdbcClient).sql(Mockito.contains("ORDER BY effective_from, id"));
    }

    @Test
    @DisplayName("未知の保存済み販売形態を正当な税率として復元しない")
    void rejectsInvalidStoredSalesForm() throws SQLException {
        // Given
        ResultSet resultSet = storedRow();
        Mockito.when(resultSet.getString("sales_form")).thenReturn("INVALID");
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<TaxRate>>any())).thenAnswer(invocation -> {
            RowMapper<TaxRate> mapper = invocation.getArgument(0);
            mapper.mapRow(resultSet, 0);
            throw new AssertionError("Invalid row mapped successfully");
        });

        // When・Then
        Assertions.assertThatThrownBy(() -> taxRateDao.selectById(stored.id()))
                .isInstanceOf(IllegalStateException.class).hasMessage("Stored tax rate is invalid");
    }

    @Test
    @DisplayName("トランザクション外の書込をSQL実行前に拒否する")
    void rejectsWritesWithoutTransaction() {
        // Given
        Mockito.verifyNoInteractions(jdbcClient);

        // When
        Throwable insertFailure = Assertions.catchThrowable(() -> taxRateDao.insert(stored));
        Throwable updateFailure = Assertions.catchThrowable(() -> taxRateDao.update(stored, 2));

        // Then
        Assertions.assertThat(insertFailure).isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(updateFailure).isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    @Test
    @DisplayName("未指定条件をNULLで束縛し空ページの総件数行を保持する")
    void selectsPageCountWithoutRows() throws SQLException {
        // Given
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getLong("total_elements")).thenReturn(3L);
        JdbcClient.MappedQuerySpec<TaxRateSearchRow> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<TaxRateSearchRow>>any())).thenAnswer(invocation -> {
            RowMapper<TaxRateSearchRow> mapper = invocation.getArgument(0);
            Mockito.when(query.list()).thenReturn(List.of(mapper.mapRow(resultSet, 0)));
            return query;
        });

        // When
        List<TaxRateSearchRow> rows = taxRateDao.selectPage(null, null, null, 2, 4L);

        // Then
        Assertions.assertThat(rows).containsExactly(
                new TaxRateSearchRow(3L, null, null, null, null, null, null, null, null));
        Mockito.verify(statement).param("taxClassificationId", null);
        Mockito.verify(statement).param("salesForm", null);
        Mockito.verify(statement).param("effectiveOn", null);
        Mockito.verify(statement).param("limit", 2);
        Mockito.verify(statement).param("offset", 4L);
        Mockito.verify(jdbcClient).sql(Mockito.contains("LEFT JOIN page_rows ON TRUE"));
    }

    private ResultSet storedRow() throws SQLException {
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getObject("id", UUID.class)).thenReturn(stored.id());
        Mockito.when(resultSet.getObject("tax_classification_id", UUID.class)).thenReturn(stored.taxClassificationId());
        Mockito.when(resultSet.getString("sales_form")).thenReturn(stored.salesForm().name());
        Mockito.when(resultSet.getObject("rate_bps", Integer.class)).thenReturn(stored.rateBps());
        Mockito.when(resultSet.getObject("effective_from", LocalDate.class)).thenReturn(stored.effectiveFrom());
        Mockito.when(resultSet.getObject("effective_to", LocalDate.class)).thenReturn(stored.effectiveTo());
        Mockito.when(resultSet.getObject("version", Long.class)).thenReturn(stored.version());
        Mockito.when(resultSet.getObject("updated_at", OffsetDateTime.class))
                .thenReturn(stored.updatedAt().atOffset(ZoneOffset.UTC));
        return resultSet;
    }
}
