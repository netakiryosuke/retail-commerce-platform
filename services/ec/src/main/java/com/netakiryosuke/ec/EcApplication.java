package com.netakiryosuke.ec;

import com.netakiryosuke.ec.infrastructure.configuration.OutboxPublisherProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(OutboxPublisherProperties.class)
public class EcApplication {
    public static void main(String[] args) {
        SpringApplication.run(EcApplication.class, args);
    }
}
