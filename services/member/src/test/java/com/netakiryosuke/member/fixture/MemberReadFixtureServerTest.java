package com.netakiryosuke.member.fixture;

import com.netakiryosuke.member.application.service.RegistrationService;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Objects;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfEnvironmentVariable(named = "MEMBER_READ_FIXTURE_TEST", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "spring.flyway.enabled=false"})
@Import(MemberReadFixtureServerTest.FixtureConfiguration.class)
class MemberReadFixtureServerTest {
    @LocalServerPort
    private int port;
    @Autowired
    private RegistrationService registrationService;

    @DynamicPropertySource
    static void fixtureProperties(DynamicPropertyRegistry registry) {
        registry.add("member.security.customer.issuer", MemberReadFixtureServerTest::issuer);
    }

    private static String issuer() {
        String value = System.getenv("MEMBER_READ_FIXTURE_ISSUER");
        if (value == null || !value.matches("https://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/realms/customer")) {
            throw new IllegalArgumentException("Owned TLS loopback issuer required");
        }
        return value;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        DataSource dataSource() {
            DataSource dataSource = MemberReadFixtureDatabase.guarded(
                    System.getenv("MEMBER_READ_FIXTURE_DB_URL"),
                    System.getenv("MEMBER_READ_FIXTURE_DB_PASSWORD"),
                    System.getenv("MEMBER_READ_FIXTURE_DB_TOKEN"),
                    "127.0.0.1",
                    Integer.parseInt(System.getenv("MEMBER_READ_FIXTURE_DB_PORT")),
                    System.getenv("MEMBER_READ_FIXTURE_DB_DATA_DIR"));
            // Bootの外部Flyway URL設定から別接続を作らないよう、このguarded DataSourceだけで既存migrationを適用する。
            Flyway.configure().dataSource(dataSource).defaultSchema("public").locations("classpath:db/migration")
                    .load().migrate();
            return dataSource;
        }
    }

    @Test
    @DisplayName("外部実Keycloak probe用の専用会員を生成し一時HTTPサーバを維持する")
    void serveProbeFixture() throws Exception {
        // Given
        String subject = Objects.requireNonNull(System.getenv("MEMBER_READ_FIXTURE_SUBJECT"));
        Path directory = Path.of(Objects.requireNonNull(System.getenv("MEMBER_READ_FIXTURE_CONTROL_DIR")));
        Assertions.assertThat(directory.isAbsolute()).isTrue();
        Assertions.assertThat(directory.toRealPath()).isEqualTo(directory);
        Assertions.assertThat(Files.getPosixFilePermissions(directory))
                .isEqualTo(PosixFilePermissions.fromString("rwx------"));
        Assertions.assertThat(Files.getOwner(directory)).isEqualTo(Files.getOwner(Path.of(System.getProperty("user.home"))));
        Path ready = directory.resolve("member-ready");
        Path stop = directory.resolve("member-stop");
        Assertions.assertThat(Files.exists(ready)).isFalse();
        Assertions.assertThat(Files.exists(stop)).isFalse();
        // When
        Member member = registrationService.registerProvisional(new AuthenticatedIdentity(issuer(), subject),
                new Consent("fixture-v1", Instant.EPOCH));
        Files.createFile(ready, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(ready, "http://127.0.0.1:" + port + "\n" + member.id() + "\n", StandardOpenOption.WRITE);
        for (int attempt = 0; attempt < 420 && !Files.exists(stop); attempt++) {
            Thread.sleep(1000);
        }
        // Then
        Assertions.assertThat(Files.isRegularFile(stop)).isTrue();
        // This acknowledges fixture lifecycle only; the external probe's own exit status is the verification evidence.
    }
}
