package com.example.transfers.models.transfer;

import com.example.transfers.models.ledger.LedgerTransaction;
import java.util.List;

/** Everything that changes when the ledger did a request, or when the payment date came. The ledger transactions are in the order they happened. */
public record TransferOutcome<T extends Transfer>(T transfer, List<LedgerTransaction> ledgerTransactions) {}
