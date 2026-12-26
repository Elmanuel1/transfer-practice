package com.example.ledger.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** What the ledger has for some payments. */
public record LedgerRecords(Map<ClientId, RecordedPayment> payments, Map<ClientId, RefusalReason> refusals) {

    public LedgerRecords {
        payments = Map.copyOf(payments);
        refusals = Map.copyOf(refusals);
    }

    /** The caller of a request that was recorded or refused must not hear that it is wrong, and nor must one that only asks. */
    public void throwIfAnsweredBefore(LedgerQuestion question, Error failed) {
        LedgerRequest request = question.request();
        RecordedPayment payment = payments.getOrDefault(request.clientId(), new RecordedPayment(Set.of()));
        if (question instanceof LedgerQuestion.ToConfirm || refusals.containsKey(request.clientId()) || !payment.recordedBy(request).isEmpty()) {
            throw failed;
        }
    }

    /** A repeat is not a new payment, so it never brings back the details of someone that were cleared. */
    public Set<OutsideAccount> outsideAccountsOfNewPayments(List<LedgerRequest> requests) {
        return requests.stream()
                .filter(request -> !payments.containsKey(request.clientId()) && !refusals.containsKey(request.clientId()))
                .flatMap(request -> request.outsideAccount().stream())
                .collect(Collectors.toSet());
    }

    /** The customers whose balances the requests can need. */
    public Set<AccountBalanceId> customersOf(List<LedgerRequest> requests) {
        Set<AccountBalanceId> customers = new HashSet<>();
        for (LedgerRequest request : requests) {
            RecordedPayment recorded = payments.getOrDefault(request.clientId(), new RecordedPayment(Set.of()));
            customers.addAll(request.customers());
            customers.addAll(recorded.customers());
            if (request instanceof LedgerRequest.Deliver) {
                recorded.sent()
                        .filter(money -> money.receiver() instanceof LedgerAccount.Customer)
                        .map(money -> new AccountBalanceId(money.receiver().id(), money.receiverCurrency()))
                        .ifPresent(customers::add);
            }
        }
        return customers;
    }
}
