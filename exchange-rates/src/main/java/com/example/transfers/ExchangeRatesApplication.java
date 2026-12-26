package com.example.transfers;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** It names what it uses of core, so it starts nothing for transfers, quotes or accounts. */
@SpringBootApplication(
        scanBasePackages = {
            "com.example.transfers.apis.exchangerate",
            "com.example.transfers.services.exchangerate",
            "com.example.transfers.repositories.exchangerate",
            "com.example.transfers.clients",
            "com.example.transfers.config",
            "com.example.transfers.database"
        })
public class ExchangeRatesApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExchangeRatesApplication.class, args);
    }
}
