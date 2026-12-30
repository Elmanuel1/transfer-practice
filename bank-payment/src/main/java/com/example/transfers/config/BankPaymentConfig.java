package com.example.transfers.config;

import com.example.bankclient.config.BankProxyClientConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Configuration
@Import(BankProxyClientConfig.class)
@EnableConfigurationProperties(BankPaymentProperties.class)
class BankPaymentConfig {}
