package com.example.transfers.config;

import com.example.transfers.models.quote.QuotePolicy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({TransferProperties.class, ExchangeRateProperties.class})
class QuotePolicyConfig {

    @Bean
    QuotePolicy quotePolicy(TransferProperties properties) {
        return new QuotePolicy(properties.feeRate(), properties.quoteValidFor(), properties.maxDaysAhead(),
                properties.defaultMaxRateChangePercent());
    }
}
