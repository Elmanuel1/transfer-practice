package com.example.ledgerreader;

import com.example.transfers.config.Metrics;
import com.example.transfers.database.DatabaseUrlCheck;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@ConfigurationPropertiesScan
@Import({Metrics.class, DatabaseUrlCheck.class})
public class LedgerReaderApplication {

    public static void main(String[] args) {
        SpringApplication.run(LedgerReaderApplication.class, args);
    }
}
