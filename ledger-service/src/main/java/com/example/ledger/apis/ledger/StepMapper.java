package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidStepException;
import com.example.ledger.exception.InvalidStepException.Field;
import com.example.ledger.generated.Transaction;
import com.example.ledger.models.step.Step;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

final class StepMapper {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,80}");

    // As many digits as the tables hold. BigDecimal itself would also read 1E+999999999, and run out of memory.
    private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,16}(\\.[0-9]{1,3})?");

    private static final int MAX_TRANSACTIONS = 10;
    private static final int MAX_ENTRIES = 100;

    private StepMapper() {}

    static Step toStep(com.example.ledger.generated.Step step) {
        String transferId = checked(Field.TRANSFER_ID, step.getTransferId(), ID);
        if (step.getTransactionsCount() > MAX_TRANSACTIONS) {
            throw new InvalidStepException(Field.TRANSACTIONS, String.valueOf(step.getTransactionsCount()));
        }
        List<LedgerTransaction> transactions = new ArrayList<>();
        for (Transaction transaction : step.getTransactionsList()) {
            if (transaction.getEntriesCount() > MAX_ENTRIES) {
                throw new InvalidStepException(Field.ENTRIES, String.valueOf(transaction.getEntriesCount()));
            }
            Currency currency = Arrays.stream(Currency.values())
                    .filter(known -> known.name().equals(transaction.getCurrency()))
                    .findFirst()
                    .orElseThrow(() -> new InvalidStepException(Field.CURRENCY, transaction.getCurrency()));
            LedgerTransactionKind kind =
                    switch (transaction.getKind()) {
                        case KIND_HOLD -> LedgerTransactionKind.HOLD;
                        case KIND_POST -> LedgerTransactionKind.POST;
                        case KIND_CANCEL -> LedgerTransactionKind.CANCEL;
                        case KIND_REVERSE -> LedgerTransactionKind.REVERSE;
                        case KIND_MOVE -> LedgerTransactionKind.MOVE;
                        case KIND_UNSPECIFIED, UNRECOGNIZED ->
                            throw new InvalidStepException(
                                    Field.KIND, transaction.getKind().name());
                    };
            transactions.add(new LedgerTransaction(
                    checked(Field.TRANSACTION_ID, transaction.getId(), ID),
                    transferId,
                    kind,
                    transaction.hasResolvesId() ? checked(Field.RESOLVES_ID, transaction.getResolvesId(), ID) : null,
                    currency,
                    transaction.getEntriesList().stream()
                            .map(entry -> new LedgerEntry(
                                    checked(Field.ACCOUNT_ID, entry.getAccountId(), ID),
                                    currency.exact(new BigDecimal(checked(Field.AMOUNT, entry.getAmount(), AMOUNT))),
                                    currency))
                            .toList()));
        }
        return new Step(transferId, transactions);
    }

    private static String checked(Field field, String value, Pattern allowed) {
        if (!allowed.matcher(value).matches()) {
            throw new InvalidStepException(field, value);
        }
        return value;
    }
}
