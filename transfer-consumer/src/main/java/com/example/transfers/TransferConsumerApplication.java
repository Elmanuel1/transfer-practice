package com.example.transfers;

import com.example.ledgerclient.config.LedgerClientConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import(LedgerClientConfig.class)
public class TransferConsumerApplication {

    public static void main(String[] args) {
        SpringApplication.run(TransferConsumerApplication.class, args);
    }
}
