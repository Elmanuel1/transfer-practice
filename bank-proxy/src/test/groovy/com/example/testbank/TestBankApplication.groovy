package com.example.testbank

import com.example.bankproxy.config.BankProxyConfig
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.context.annotation.Import

/** An app of a bank, in a package of its own, as a real one is. So it gets from the library only what BankProxyConfig gives. */
@SpringBootApplication
@Import(BankProxyConfig)
class TestBankApplication {}
