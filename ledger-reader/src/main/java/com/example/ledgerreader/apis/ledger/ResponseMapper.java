package com.example.ledgerreader.apis.ledger;

import com.example.ledger.generated.Balance;
import com.example.ledger.generated.Entry;
import com.example.ledger.generated.FindBalancesResponse;
import com.example.ledger.generated.FindEntriesResponse;
import com.example.ledgerreader.models.accountbalance.AccountBalance;
import com.example.ledgerreader.models.ledger.LedgerEntry;
import com.example.ledgerreader.models.ledger.Party;
import com.google.protobuf.Timestamp;
import java.util.List;

final class ResponseMapper {

    private ResponseMapper() {}

    static FindBalancesResponse toBalances(List<AccountBalance> balances) {
        FindBalancesResponse.Builder response = FindBalancesResponse.newBuilder();
        for (AccountBalance found : balances) {
            Balance.Builder balance = response.addBalancesBuilder()
                    .setCurrency(found.currency().name())
                    .setAmount(found.available().toPlainString());
            found.posted().ifPresent(posted -> balance.setPostedAmount(posted.toPlainString()));
        }
        return response.build();
    }

    static FindEntriesResponse toEntries(List<LedgerEntry> entries) {
        FindEntriesResponse.Builder response = FindEntriesResponse.newBuilder();
        for (LedgerEntry found : entries) {
            Entry.Builder entry = response.addEntriesBuilder()
                    .setId(found.id())
                    .setProduct(found.product())
                    .setClientId(found.clientId())
                    .setTime(Timestamp.newBuilder()
                            .setSeconds(found.time().getEpochSecond())
                            .setNanos(found.time().getNano()))
                    .setDescription(found.description())
                    .setCurrency(found.currency().name());
            String amount = found.amount().abs().toPlainString();
            if (found.amount().signum() < 0) {
                entry.setDebit(amount);
            }
            if (found.amount().signum() > 0) {
                entry.setCredit(amount);
            }
            Party other = found.other();
            other.name().ifPresent(entry.getOtherBuilder()::setName);
            other.bank().ifPresent(entry.getOtherBuilder()::setBank);
            other.accountNumber().ifPresent(entry.getOtherBuilder()::setAccountNumber);
        }
        return response.build();
    }
}
