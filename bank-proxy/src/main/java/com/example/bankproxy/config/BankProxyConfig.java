package com.example.bankproxy.config;

import com.example.transfers.database.ConfirmedTransactionManager;
import com.example.transfers.database.Database;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The app of a bank imports this, and bank-proxy.properties with its settings. */
@Configuration
@ComponentScan("com.example.bankproxy")
@Import({Database.class, ConfirmedTransactionManager.class})
public class BankProxyConfig {}
