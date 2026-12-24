package com.example.ledger.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the ledger has for some payments. */
public record LedgerRecords(Map<ClientId, RecordedPayment> payments, Map<ClientId, RefusalReason> refusals) {

    public LedgerRecords {
        payments = Map.copyOf(payments);
        refusals = Map.copyOf(refusals);
    }

    /** The customers whose balances the requests can need. */
    public Set<AccountBalanceId> customersOf(List<LedgerRequest> requests) {
        Set<AccountBalanceId> customers = new HashSet<>();
        for (LedgerRequest request : requests) {
            RecordedPayment recorded = payments.getOrDefault(request.clientId(), new RecordedPayment(Set.of()));
            customers.addAll(request.customers());
            customers.addAll(recorded.customers());
            if (request instanceof LedgerRequest.Deliver deliver) {
                recorded.sent()
                        .map(LedgerTransaction::receiver)
                        .filter(LedgerAccount.Customer.class::isInstance)
                        .map(receiver -> new AccountBalanceId(receiver.id(), deliver.received().currency()))
                        .ifPresent(customers::add);
            }
        }
        return customers;
    }
}
