package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.EcPrice;
import com.netakiryosuke.ec.domain.repository.EcPriceRepository;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcEcPriceRepository implements EcPriceRepository {
    private final JdbcClient jdbcClient;

    public JdbcEcPriceRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<EcPrice> findByEcProductIdAndSkuId(UUID ecProductId, UUID skuId) {
        return jdbcClient.sql("""
                        SELECT
                            price_id,
                            ec_product_id,
                            sku_id,
                            amount,
                            price_type,
                            effective_from,
                            effective_to,
                            version
                        FROM ec.ec_prices
                        WHERE ec_product_id = :ecProductId AND sku_id = :skuId
                        ORDER BY effective_from, price_id
                        """)
                .param("ecProductId", ecProductId)
                .param("skuId", skuId)
                .query(this::mapPrice)
                .list();
    }

    @Override
    public Optional<EcPrice> findByEcProductIdAndSkuIdAndId(UUID ecProductId, UUID skuId, UUID ecPriceId) {
        return jdbcClient.sql("""
                        SELECT
                            price_id,
                            ec_product_id,
                            sku_id,
                            amount,
                            price_type,
                            effective_from,
                            effective_to,
                            version
                        FROM ec.ec_prices
                        WHERE ec_product_id = :ecProductId AND sku_id = :skuId AND price_id = :ecPriceId
                        """)
                .param("ecProductId", ecProductId)
                .param("skuId", skuId)
                .param("ecPriceId", ecPriceId)
                .query(this::mapPrice)
                .optional();
    }

    private boolean lockSku(UUID ecProductId, UUID skuId) {
        requireWriteTransaction();
        return jdbcClient.sql("""
                        SELECT sku_id
                        FROM ec.ec_skus
                        WHERE ec_product_id = :ecProductId AND sku_id = :skuId
                        FOR UPDATE
                        """)
                .param("ecProductId", ecProductId)
                .param("skuId", skuId)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    @Override
    public EcPrice save(EcPrice ecPrice) {
        requireWriteTransaction();
        if (ecPrice.version() != 0) {
            throw new IllegalArgumentException("新規EC価格版は初期版である必要があります");
        }
        OffsetDateTime effectiveFrom = toDatabaseTime(ecPrice.effectiveFrom());
        OffsetDateTime effectiveTo = ecPrice.effectiveTo() == null ? null : toDatabaseTime(ecPrice.effectiveTo());
        if (!lockSku(ecPrice.ecProductId(), ecPrice.skuId())) {
            throw new IllegalArgumentException("対象EC SKUが存在しません");
        }
        int inserted = jdbcClient.sql("""
                        INSERT INTO ec.ec_prices
                            (price_id, ec_product_id, sku_id, amount, price_type, effective_from, effective_to, version)
                        VALUES
                            (:priceId, :ecProductId, :skuId, :amount, :priceType, :effectiveFrom, :effectiveTo, 0)
                        """)
                .param("priceId", ecPrice.id())
                .param("ecProductId", ecPrice.ecProductId())
                .param("skuId", ecPrice.skuId())
                .param("amount", ecPrice.amount())
                .param("priceType", ecPrice.priceType().name())
                .param("effectiveFrom", effectiveFrom)
                .param("effectiveTo", effectiveTo)
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("EC価格版を保存できません");
        }
        return ecPrice;
    }

    private EcPrice mapPrice(ResultSet resultSet, int rowNumber) throws SQLException {
        OffsetDateTime effectiveTo = resultSet.getObject("effective_to", OffsetDateTime.class);
        return new EcPrice(resultSet.getObject("price_id", UUID.class),
                resultSet.getObject("ec_product_id", UUID.class),
                resultSet.getObject("sku_id", UUID.class),
                resultSet.getLong("amount"),
                PriceType.valueOf(resultSet.getString("price_type")),
                resultSet.getObject("effective_from", OffsetDateTime.class).toInstant(),
                effectiveTo == null ? null : effectiveTo.toInstant(),
                resultSet.getLong("version"));
    }

    private OffsetDateTime toDatabaseTime(Instant instant) {
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("EC価格版の日時精度が保存形式を超えています");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("EC価格版の保存には書込トランザクションが必要です");
        }
    }
}
