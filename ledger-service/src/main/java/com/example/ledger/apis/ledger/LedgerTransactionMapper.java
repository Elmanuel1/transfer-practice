package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.Entry;
import com.example.ledger.generated.Transaction;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

final class LedgerTransactionMapper {

    // As many digits as the tables hold, and not zero. BigDecimal itself would also read 1E+999999999, and run out of memory.
    private static final Pattern AMOUNT = Pattern.compile("-?(?=.*[1-9])[0-9]{1,16}(\\.[0-9]{1,3})?");

    private static final int MAX_ENTRIES = 100;

    private LedgerTransactionMapper() {}

    static LedgerTransaction toTransaction(String transferId, Transaction transaction) {
        String id = Require.id(Field.TRANSACTION_ID, transaction.getId());
        LedgerTransactionKind kind =
                switch (transaction.getKind()) {
                    case KIND_HOLD -> LedgerTransactionKind.HOLD;
                    case KIND_POST -> LedgerTransactionKind.POST;
                    case KIND_CANCEL -> LedgerTransactionKind.CANCEL;
                    case KIND_REVERSE -> LedgerTransactionKind.REVERSE;
                    case KIND_MOVE -> LedgerTransactionKind.MOVE;
                    case KIND_UNSPECIFIED, UNRECOGNIZED ->
                        throw new InvalidLedgerRequestException(Field.KIND, transaction.getKind().name());
                };

        boolean needsParent = kind != LedgerTransactionKind.HOLD && kind != LedgerTransactionKind.MOVE;
        Require.that(needsParent == transaction.hasParentLedgerTransactionId(), Field.PARENT_LEDGER_TRANSACTION_ID, id);
        String parentId = needsParent
                ? Require.id(Field.PARENT_LEDGER_TRANSACTION_ID, transaction.getParentLedgerTransactionId())
                : null;

        Currency currency = Arrays.stream(Currency.values())
                .filter(known -> known.name().equals(transaction.getCurrency()))
                .findFirst()
                .orElseThrow(() -> new InvalidLedgerRequestException(Field.CURRENCY, transaction.getCurrency()));

        Require.that(transaction.getEntriesCount() <= MAX_ENTRIES, Field.ENTRIES, transaction.getEntriesCount());
        List<LedgerEntry> entries = new ArrayList<>();
        for (Entry entry : transaction.getEntriesList()) {
            String accountId = Require.id(Field.ACCOUNT_ID, entry.getAccountId());
            Require.that(AMOUNT.matcher(entry.getAmount()).matches(), Field.AMOUNT, entry.getAmount());
            entries.add(new LedgerEntry(accountId, currency.exact(new BigDecimal(entry.getAmount())), currency));
        }
        return new LedgerTransaction(id, transferId, kind, parentId, currency, entries);
    }
}
