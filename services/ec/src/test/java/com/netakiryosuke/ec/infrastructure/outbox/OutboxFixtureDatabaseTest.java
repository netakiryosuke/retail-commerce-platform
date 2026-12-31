package com.netakiryosuke.ec.infrastructure.outbox;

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
        // When / Then
        for (String url : urls) {
            Assertions.assertThatThrownBy(() -> OutboxFixtureDatabase.initialize(
                    url, "test", "0123456789abcdef0123456789abcdef0123456789abcdef"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
