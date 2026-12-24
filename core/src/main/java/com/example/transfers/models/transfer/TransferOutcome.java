package com.example.transfers.models.transfer;

import com.example.transfers.models.ledger.LedgerTransaction;
import java.util.List;

/** Everything that a new transfer, its payment date or a bank event changes. The ledger transactions are in the order they happened. */
public record TransferOutcome<T extends Transfer>(T transfer, List<LedgerTransaction> ledgerTransactions) {}
