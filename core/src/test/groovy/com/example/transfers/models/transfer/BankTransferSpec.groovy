package com.example.transfers.models.transfer

import com.example.transfers.exception.ReturnNotApplicableException
import com.example.transfers.exception.TransferNotFoundException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.quote.QuoteRow
import com.example.transfers.models.transfer.WaitingTransfer.Deliver
import com.example.transfers.models.transfer.WaitingTransfer.Return
import spock.lang.Specification

import static com.example.transfers.models.transfer.WaitingTransferSpec.INSIDE
import static com.example.transfers.models.transfer.WaitingTransferSpec.NOW
import static com.example.transfers.models.transfer.WaitingTransferSpec.OUTSIDE
import static com.example.transfers.models.transfer.WaitingTransferSpec.QUOTED
import static com.example.transfers.models.transfer.WaitingTransferSpec.SINCE
import static com.example.transfers.models.transfer.WaitingTransferSpec.WAITING

class BankTransferSpec extends Specification {

    static final BankTransfer.InProgress IN_PROGRESS = new BankTransfer.InProgress('tr', OUTSIDE, QUOTED)
    static final BankTransfer.Settled SETTLED = new BankTransfer.Settled('tr', OUTSIDE, QUOTED, null)

    def "one that is #transfer.class.simpleName is read as it was saved"() {
        expect:
        TransferRow.from(transfer).toTransfer(QuoteRow.from(OUTSIDE).toQuote()) == transfer

        where:
        transfer << [IN_PROGRESS, SETTLED,
                     new BankTransfer.ReturnedEarly('tr', OUTSIDE, QUOTED, 'AC04', null),
                     new BankTransfer.Rejected('tr', OUTSIDE, QUOTED, 'AC01', null),
                     new BankTransfer.Returned('tr', OUTSIDE, QUOTED, 'AC04', null)]
    }

    def "money that comes back from the bank goes to the sender, after the bank got it: #name"() {
        expect:
        paid.returned('AC04', NOW) == next
        ended(next) == new BankTransfer.Returned('tr', OUTSIDE, QUOTED, 'AC04', null)

        where:
        name                          | paid                           | next
        'settled'                     | SETTLED                        | new Return(SETTLED, 'AC04', NOW)
        'the ledger has not answered' | new Deliver(IN_PROGRESS, SINCE) | new Deliver(IN_PROGRESS.returnEarly('AC04'), SINCE)
    }

    def "no money can come back for a payment that is #transfer.class.simpleName and #status"() {
        when:
        transfer.returned('AC04', NOW)

        then:
        def refused = thrown(ReturnNotApplicableException)
        refused.message == "Transfer tr is $status, so its money cannot come back from the bank"

        where:
        transfer << [IN_PROGRESS,
                     new WaitingForBank(IN_PROGRESS, BankRequest.RESULT, SINCE),
                     new BankTransfer.Rejected('tr', OUTSIDE, QUOTED, 'AC01', null),
                     new BankTransfer.Returned('tr', OUTSIDE, QUOTED, 'AC04', null)] +
                WAITING.findAll { it.key != 'IN_PROGRESS DELIVER' }.values()
        status = transfer.status()
    }

    def "a bank has no part in a payment of another bank, inside, or before its payment date"() {
        when:
        transfer.sentThrough(bank)

        then:
        thrown(TransferNotFoundException)

        where:
        transfer                                      | bank
        SETTLED                                       | Bank.NORTH
        new CompletedTransfer('tr', INSIDE, QUOTED)   | Bank.PARTNER
        new ScheduledTransfer('tr', OUTSIDE)          | Bank.PARTNER
        new CancelledTransfer('tr', OUTSIDE, null)    | Bank.PARTNER
    }

    // What the transfer is when the ledger did all that it waits for.
    private static Transfer ended(Transfer transfer) {
        transfer instanceof WaitingTransfer ? ended(transfer.recorded(NOW)) : transfer
    }
}
