package com.netakiryosuke.ec.infrastructure.outbox;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OutboxFixtureDatabaseTest {
    @Test
    @DisplayName("別DB・外部ホスト・接続オプションを指定したURLはDBへの接続前に拒絶する")
    void rejectUntrustedDatabaseUrls() {
        // Given
        String[] urls = {
            "jdbc:postgresql://127.0.0.1:5432/ec",
            "jdbc:postgresql://db:5432/ec_outbox_test",
            "jdbc:postgresql://127.0.0.1:5432/ec_outbox_test?currentSchema=public",
            "jdbc:postgresql://127.0.0.1:65536/ec_outbox_test"
        };
        // When
        List<Throwable> failures = Arrays.stream(urls)
                .map(url -> Assertions.catchThrowable(() -> OutboxFixtureDatabase.guarded(url,
                        "0123456789abcdef0123456789abcdef0123456789abcdef",
                        "0123456789abcdef0123456789abcdef0123456789abcdef", "127.0.0.1", 5432, null)))
                .toList();
        // Then
        Assertions.assertThat(failures).allSatisfy(failure ->
                Assertions.assertThat(failure).isInstanceOf(IllegalArgumentException.class));
    }

    @Test
    @DisplayName("別の接続資格情報は物理接続前に拒絶する")
    void rejectOtherCredentials() {
        // Given
        String secret = "0123456789abcdef0123456789abcdef0123456789abcdef";
        DataSource dataSource = OutboxFixtureDatabase.guarded(
                "jdbc:postgresql://127.0.0.1:1/ec_outbox_test", secret, secret, "127.0.0.1", 1, null);
        // When
        Throwable failure = Assertions.catchThrowable(() -> dataSource.getConnection("other", secret));
        // Then
        Assertions.assertThat(failure).isInstanceOf(SQLException.class)
                .hasMessage("使い捨てfixture以外の接続資格情報は許可しません");
    }
}
