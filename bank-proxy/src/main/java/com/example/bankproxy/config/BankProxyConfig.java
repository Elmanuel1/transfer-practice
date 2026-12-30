package com.example.bankproxy.config;

import com.example.bank.generated.BankProto;
import com.example.transfers.apis.request.RequestInterceptor;
import com.example.transfers.apis.request.RequestValidator;
import com.example.transfers.config.Metrics;
import com.example.transfers.database.ConfirmedTransactionManager;
import com.example.transfers.database.Database;
import com.example.transfers.database.DatabaseUrlCheck;
import com.example.transfers.database.StandbyWait;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The app of a bank imports this and bank-proxy.properties. It adds a translator for each request, a BankMessageTranslator, a
 * BankSignatureVerifier and its settings.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(BankProxyProperties.class)
@ComponentScan("com.example.bankproxy")
@Import({Database.class, ConfirmedTransactionManager.class, StandbyWait.class, DatabaseUrlCheck.class, Metrics.class})
public class BankProxyConfig {

    @Bean
    @GlobalServerInterceptor
    RequestInterceptor requestInterceptor() {
        return new RequestInterceptor(new RequestValidator(BankProto.getDescriptor()));
    }
}
