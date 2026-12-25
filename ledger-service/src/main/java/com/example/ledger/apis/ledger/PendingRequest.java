package com.example.ledger.apis.ledger;

import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRequest;
import java.util.concurrent.CompletableFuture;

/** A request, and the caller that waits for its answer. */
record PendingRequest(LedgerRequest request, CompletableFuture<LedgerAnswer> answer) {}
