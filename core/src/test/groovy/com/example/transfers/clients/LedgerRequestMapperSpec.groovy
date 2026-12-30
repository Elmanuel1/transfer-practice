package com.example.transfers.clients

import com.example.ledgerclient.models.ledger.LedgerRequest
import com.example.ledgerclient.models.ledger.Receiver
import com.example.transfers.SampleData
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.models.transfer.*
import com.example.transfers.models.transfer.FirstRequest.Pay
import com.example.transfers.models.transfer.FirstRequest.Send
import com.example.transfers.models.transfer.WaitingTransfer.Deliver
import com.example.transfers.models.transfer.WaitingTransfer.DeliverInside
import com.example.transfers.models.transfer.WaitingTransfer.Return
import spock.lang.Specification

import java.time.Instant

import static com.example.transfers.models.currency.Currency.EUR
import static com.example.transfers.models.currency.Currency.USD

class LedgerRequestMapperSpec extends Specification {

    static final Instant NOW = Instant.EPOCH
    static final Price QUOTED = new Price(1.00, 0.92, 92, EUR)
    static final Price OF_THE_DAY = new Price(1.00, 0.90, 90, EUR)
    static final Quote INSIDE = SampleData.quote(SampleData.order('acc_a', 100, new Counterparty.OurAccount('acc_b')), QUOTED, null)
    static final Quote OUTSIDE = SampleData.quote(SampleData.order('acc_a', 100), QUOTED, Bank.NORTH)
    static final Quote WITHOUT_DETAILS = SampleData.quote(SampleData.order('acc_a', 100, new Counterparty.Outside('Ada', null, null)), QUOTED, Bank.NORTH)
    static final BankTransfer.InProgress IN_PROGRESS = new BankTransfer.InProgress('tr', OUTSIDE, OF_THE_DAY)

    def "#waiting.class.simpleName of a transfer that is #waiting.status() asks for #expected"() {
        expect:
        LedgerRequestMapper.toRequest(waiting) == expected

        where:
        waiting                                                        | expected
        new Pay(new CompletedTransfer('tr', INSIDE, QUOTED), NOW)      | new LedgerRequest.Pay('acc_a', 100.00, 1.00, USD, 'acc_b', 92.00, EUR)
        new Send(new ScheduledTransfer('tr', INSIDE), NOW)             | new LedgerRequest.Send('acc_a', 100.00, 1.00, USD, new Receiver.Customer('acc_b'), EUR, null)
        new Send(new ScheduledTransfer('tr', OUTSIDE), NOW)            | toAda('DEUTDEFF', 'DE89370400440532013000')
        new Send(new BankTransfer.InProgress('tr', OUTSIDE, QUOTED), NOW) | toAda('DEUTDEFF', 'DE89370400440532013000')
        new Send(new ScheduledTransfer('tr', WITHOUT_DETAILS), NOW)    | toAda('', '')
        new DeliverInside(new ScheduledTransfer('tr', INSIDE), OF_THE_DAY, NOW) | new LedgerRequest.Deliver(90.00, EUR, null)
        new Deliver(IN_PROGRESS, NOW)                                      | new LedgerRequest.Deliver(90.00, EUR, Bank.NORTH)
        new Deliver(IN_PROGRESS.returnEarly('AC04'), NOW)                  | new LedgerRequest.Deliver(90.00, EUR, Bank.NORTH)
        new Return(new ScheduledTransfer('tr', INSIDE), null, NOW)     | new LedgerRequest.Return(false)
        new Return(IN_PROGRESS, 'AC04', NOW)                               | new LedgerRequest.Return(false)
        new Return(new BankTransfer.Settled('tr', OUTSIDE, OF_THE_DAY, null), 'AC04', NOW) | new LedgerRequest.Return(true)
    }

    private static LedgerRequest toAda(String bank, String accountNumber) {
        new LedgerRequest.Send('acc_a', 100.00, 1.00, USD, new Receiver.Outside('Ada', bank, accountNumber), EUR, Bank.NORTH)
    }
}
