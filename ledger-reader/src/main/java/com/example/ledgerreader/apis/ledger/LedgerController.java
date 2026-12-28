package com.example.ledgerreader.apis.ledger;

import com.example.ledger.generated.FindBalancesRequest;
import com.example.ledger.generated.FindBalancesResponse;
import com.example.ledger.generated.FindEntriesRequest;
import com.example.ledger.generated.FindEntriesResponse;
import com.example.ledger.generated.LedgerReaderGrpc;
import com.example.ledgerreader.services.accountbalance.AccountBalanceService;
import com.example.ledgerreader.services.ledger.LedgerService;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class LedgerController extends LedgerReaderGrpc.LedgerReaderImplBase {

    private final AccountBalanceService balances;
    private final LedgerService ledger;

    @Override
    public void findBalances(FindBalancesRequest request, StreamObserver<FindBalancesResponse> response) {
        response.onNext(ResponseMapper.toBalances(balances.findAll(RequestMapper.toAccountId(request.getAccountId()), request.getWithPostedAmount())));
        response.onCompleted();
    }

    @Override
    public void findEntries(FindEntriesRequest request, StreamObserver<FindEntriesResponse> response) {
        response.onNext(ResponseMapper.toEntries(
                ledger.findEntriesBefore(RequestMapper.toAccountId(request.getAccountId()), RequestMapper.toBeforeId(request.getBeforeId()))));
        response.onCompleted();
    }
}
