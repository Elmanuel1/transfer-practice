package com.example.ledger.models.accountbalance;

import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;

/**
 * The balances of the customers who paid or got money lately, so that the writer does not read them again. They stay true
 * because only the writer changes a balance. So each lock starts with an empty one.
 */
@RequiredArgsConstructor
public final class RememberedBalances {

    // In the order in which they were last used.
    private final LinkedHashMap<AccountBalanceId, AccountBalance> balances = new LinkedHashMap<>(16, 0.75f, true);
    private final int limit;

    public Set<AccountBalanceId> missing(Set<AccountBalanceId> ids) {
        return ids.stream().filter(id -> balances.get(id) == null).collect(Collectors.toSet());
    }

    /** Leaves out those that it does not have. */
    public List<AccountBalance> of(Set<AccountBalanceId> ids) {
        return ids.stream().map(balances::get).filter(Objects::nonNull).toList();
    }

    /** Forgets those that were used the longest ago when there are too many. */
    public void addAll(List<AccountBalance> more) {
        more.forEach(balance -> balances.put(balance.id(), balance));
        while (balances.size() > limit) {
            balances.pollFirstEntry();
        }
    }

    public void clear() {
        balances.clear();
    }
}
