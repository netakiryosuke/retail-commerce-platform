package com.netakiryosuke.ec.infrastructure.outbox;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.flywaydb.core.Flyway;

final class OutboxFixtureDatabase {
    private static final Pattern FIXTURE_URL = Pattern.compile(
            "jdbc:postgresql://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/ec_outbox_test");

    private OutboxFixtureDatabase() {
    }

    static void requireFixtureUrl(String url) {
        Matcher matcher = FIXTURE_URL.matcher(url == null ? "" : url);
        if (!matcher.matches() || Integer.parseInt(matcher.group(1)) > 65535) {
            throw new IllegalArgumentException("専用のループバックfixture DB URLが必要です");
        }
    }

    static DataSource initialize(String url, String password, String token) {
        requireFixtureUrl(url);
        if (password == null || password.isBlank() || token == null || !token.matches("[0-9a-f]{48}")) {
            throw new IllegalArgumentException("使い捨てfixtureの認証情報と識別子が必要です");
        }
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, "ec_outbox_fixture", password);
        JdbcClient jdbcClient = JdbcClient.create(dataSource);
        String databaseName = jdbcClient.sql("SELECT CURRENT_DATABASE()").query(String.class).single();
        String databaseMarker = jdbcClient.sql("SELECT marker FROM fixture_control.fixture_markers")
                .query(String.class).single();
        if (!"ec_outbox_test".equals(databaseName) || !token.equals(databaseMarker)) {
            throw new IllegalArgumentException("使い捨てfixture DBの識別子が一致しません");
        }

        // URLとDB上の一回限りの識別子を照合してからのみマイグレーションする。
        Flyway.configure().dataSource(dataSource).defaultSchema("public")
                .locations("classpath:db/migration", "classpath:typed-outbox/db/migration")
                .load().migrate();
        return dataSource;
    }
}
