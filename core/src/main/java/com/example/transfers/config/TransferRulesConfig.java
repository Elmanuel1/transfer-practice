package com.example.transfers.config;

import com.example.transfers.models.quote.TransferRules;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({TransferProperties.class, ExchangeRateProperties.class})
class TransferRulesConfig {

    @Bean
    TransferRules transferRules(TransferProperties properties) {
        return new TransferRules(properties.feeRate(), properties.quoteValidFor(), properties.maxDaysAhead(),
                properties.defaultMaxRateChangePercent());
    }
}
