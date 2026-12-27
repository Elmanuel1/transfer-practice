package com.example.transfers

import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.models.quote.TransferOrder

import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.USD

class SampleData {

    static final Counterparty ADA = new Counterparty.Outside('Ada', 'DE89370400440532013000', 'DEUTDEFF')
    static final Map ADA_JSON = [name: 'Ada', accountNumber: 'DE89370400440532013000', bank: 'DEUTDEFF']

    static TransferOrder order(String from, BigDecimal amount, Counterparty to = ADA, Currency received = null, LocalDate date = null, BigDecimal limit = null) {
        new TransferOrder(from, amount, USD, to, received, date, limit, null)
    }

    static Quote quote(TransferOrder order, Price price, Bank bank = Bank.PARTNER, Instant expiresAt = Instant.EPOCH) {
        new Quote('qt', 'key', bank, order, order, price, expiresAt)
    }
}
