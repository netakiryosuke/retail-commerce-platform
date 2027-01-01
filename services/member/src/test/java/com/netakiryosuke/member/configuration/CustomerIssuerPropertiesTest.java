package com.netakiryosuke.member.configuration;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CustomerIssuerPropertiesTest {
    @Test
    @DisplayName("信頼済みcustomer Realm設定だけから固定JWKとUserInfo接続先を導出する")
    void fixedEndpoints() {
        // Given
        String issuer = "https://id.example.test/realms/customer";
        // When
        CustomerIssuerProperties properties = new CustomerIssuerProperties(issuer);
        // Then
        Assertions.assertThat(properties.jwkSetUri().toString()).isEqualTo(issuer + "/protocol/openid-connect/certs");
        Assertions.assertThat(properties.userInfoUri().toString()).isEqualTo(issuer + "/protocol/openid-connect/userinfo");
    }

    @Test
    @DisplayName("スタッフRealm、外部HTTP、任意queryと資格情報のあるissuer設定を拒否する")
    void invalidIssuers() {
        // Given
        String[] invalidIssuers = {"https://id.example.test/realms/staff",
                "http://id.example.test/realms/customer", "https://id.example.test/realms/customer?issuer=other",
                "https://user@id.example.test/realms/customer"};
        // When
        List<Throwable> failures = Arrays.stream(invalidIssuers)
                .map(issuer -> Assertions.catchThrowable(() -> new CustomerIssuerProperties(issuer))).toList();
        // Then
        Assertions.assertThat(failures).allSatisfy(failure ->
                Assertions.assertThat(failure).isInstanceOf(IllegalArgumentException.class));
    }
}
