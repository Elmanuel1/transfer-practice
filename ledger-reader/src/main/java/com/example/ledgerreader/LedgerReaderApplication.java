package com.example.ledgerreader;

import com.example.transfers.config.Metrics;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@ConfigurationPropertiesScan
@Import(Metrics.class)
public class LedgerReaderApplication {

    public static void main(String[] args) {
        SpringApplication.run(LedgerReaderApplication.class, args);
    }
}
