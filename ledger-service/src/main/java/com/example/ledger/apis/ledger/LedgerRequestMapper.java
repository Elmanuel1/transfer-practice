package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.Transaction;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

final class LedgerRequestMapper {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,80}");

    // As many digits as the tables hold. BigDecimal itself would also read 1E+999999999, and run out of memory.
    private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,16}(\\.[0-9]{1,3})?");

    private static final int MAX_TRANSACTIONS = 10;
    private static final int MAX_ENTRIES = 100;

    private LedgerRequestMapper() {}

    static LedgerRequest toRequest(RecordRequest request) {
        String transferId = checked(Field.TRANSFER_ID, request.getTransferId(), ID);
        if (request.getTransactionsCount() > MAX_TRANSACTIONS) {
            throw new InvalidLedgerRequestException(Field.TRANSACTIONS, String.valueOf(request.getTransactionsCount()));
        }
        List<LedgerTransaction> transactions = new ArrayList<>();
        for (Transaction transaction : request.getTransactionsList()) {
            if (transaction.getEntriesCount() > MAX_ENTRIES) {
                throw new InvalidLedgerRequestException(Field.ENTRIES, String.valueOf(transaction.getEntriesCount()));
            }
            Currency currency = Arrays.stream(Currency.values())
                    .filter(known -> known.name().equals(transaction.getCurrency()))
                    .findFirst()
                    .orElseThrow(() -> new InvalidLedgerRequestException(Field.CURRENCY, transaction.getCurrency()));
            LedgerTransactionKind kind =
                    switch (transaction.getKind()) {
                        case KIND_HOLD -> LedgerTransactionKind.HOLD;
                        case KIND_POST -> LedgerTransactionKind.POST;
                        case KIND_CANCEL -> LedgerTransactionKind.CANCEL;
                        case KIND_REVERSE -> LedgerTransactionKind.REVERSE;
                        case KIND_MOVE -> LedgerTransactionKind.MOVE;
                        case KIND_UNSPECIFIED, UNRECOGNIZED ->
                            throw new InvalidLedgerRequestException(
                                    Field.KIND, transaction.getKind().name());
                    };
            transactions.add(new LedgerTransaction(
                    checked(Field.TRANSACTION_ID, transaction.getId(), ID),
                    transferId,
                    kind,
                    transaction.hasParentLedgerTransactionId() ? checked(Field.PARENT_LEDGER_TRANSACTION_ID, transaction.getParentLedgerTransactionId(), ID) : null,
                    currency,
                    transaction.getEntriesList().stream()
                            .map(entry -> new LedgerEntry(
                                    checked(Field.ACCOUNT_ID, entry.getAccountId(), ID),
                                    currency.exact(new BigDecimal(checked(Field.AMOUNT, entry.getAmount(), AMOUNT))),
                                    currency))
                            .toList()));
        }
        return new LedgerRequest(transferId, transactions);
    }

    private static String checked(Field field, String value, Pattern allowed) {
        if (!allowed.matcher(value).matches()) {
            throw new InvalidLedgerRequestException(field, value);
        }
        return value;
    }
}
