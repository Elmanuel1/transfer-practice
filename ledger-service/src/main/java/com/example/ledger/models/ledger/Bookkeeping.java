package com.example.ledger.models.ledger;

import java.util.stream.Stream;

/** What the requests share when they turn into ledger transactions. */
final class Bookkeeping {

    private Bookkeeping() {}

    /** Each transaction is in one currency, so our exchange account stands between two of them. */
    static Stream<LedgerTransaction> between(LedgerTransaction whole, Amount received) {
        if (whole.amount().currency() == whole.receiverCurrency()) {
            return Stream.of(whole);
        }
        LedgerAccount exchange = new LedgerAccount.Exchange();
        return Stream.of(
                new LedgerTransaction(
                        whole.clientId(), whole.from(), exchange, whole.amount(), whole.sender(), whole.receiver(), whole.receiverCurrency(), whole.description()),
                new LedgerTransaction(
                        whole.clientId(), exchange, whole.to(), received, whole.sender(), whole.receiver(), whole.receiverCurrency(), whole.description()));
    }

    /** Empty when the fee is zero. */
    static Stream<LedgerTransaction> feeOf(ClientId id, SentMoney sent) {
        LedgerAccount sender = new LedgerAccount.Customer(sent.accountId());
        LedgerAccount income = new LedgerAccount.FeeIncome();
        return Stream.of(new Amount(sent.fee(), sent.amount().currency()))
                .filter(fee -> fee.value().signum() > 0)
                .map(fee -> new LedgerTransaction(id, sender, income, fee, sender, income, fee.currency(), Description.FEE));
    }

    static LedgerTransaction sentBefore(LedgerRequest request, RecordedPayment recorded) {
        return recorded.sent().orElseThrow(() -> recorded.cannotBeFollowedBy(request));
    }
}
