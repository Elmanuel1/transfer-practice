package com.example.transfers

import com.example.transfers.models.account.Balance
import com.example.transfers.models.account.BalanceId
import com.example.transfers.models.account.Holder
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.models.quote.TransferOrder

import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.USD

class Samples {

    static final Counterparty ADA = new Counterparty.Outside('Ada', 'DE89370400440532013000', 'DEUTDEFF')
    static final Map ADA_JSON = [name: 'Ada', accountNumber: 'DE89370400440532013000', bank: 'DEUTDEFF']
    static final Holder HOLDER = new Holder('Alice', '1 Street', '10001', 'New York', 'US')

    static TransferOrder order(String from, BigDecimal amount, Counterparty to = ADA, Currency received = null, LocalDate date = null, BigDecimal limit = null) {
        new TransferOrder(from, amount, USD, to, received, date, limit, null)
    }

    static Quote quote(TransferOrder order, Price price, Bank bank = Bank.PARTNER, Instant expiresAt = Instant.EPOCH) {
        new Quote('qt', 'key', bank, order, price, expiresAt)
    }

    static Balance balance(BigDecimal posted, BigDecimal held, Currency currency = USD) {
        new Balance(new BalanceId('acc', currency), posted, held)
    }
}
