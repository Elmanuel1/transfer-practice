package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.models.ledger.LedgerRequest;

final class LedgerRequestMapper {

    private static final int MAX_TRANSACTIONS = 10;

    private LedgerRequestMapper() {}

    static LedgerRequest toRequest(RecordRequest request) {
        int count = request.getTransactionsCount();
        Require.that(count >= 1 && count <= MAX_TRANSACTIONS, Field.TRANSACTIONS, count);
        String transferId = Require.id(Field.TRANSFER_ID, request.getTransferId());
        return new LedgerRequest(
                transferId,
                request.getTransactionsList().stream()
                        .map(transaction -> LedgerTransactionMapper.toTransaction(transferId, transaction))
                        .toList());
    }
}
