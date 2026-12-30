package com.example.fictionalbankproxy;

import com.example.bankproxy.config.BankProxyConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@ConfigurationPropertiesScan
@Import(BankProxyConfig.class)
public class FictionalBankProxyApplication {

    public static void main(String[] args) {
        SpringApplication.run(FictionalBankProxyApplication.class, args);
    }
}
