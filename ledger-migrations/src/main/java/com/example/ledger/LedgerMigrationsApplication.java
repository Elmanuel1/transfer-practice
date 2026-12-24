package com.example.ledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Flyway changes the tables while the app starts. Nothing runs after that, so the app exits. */
@SpringBootApplication
public class LedgerMigrationsApplication {

    public static void main(String[] args) {
        SpringApplication.run(LedgerMigrationsApplication.class, args);
    }
}
