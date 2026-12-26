package com.example.ledgerclient.clients;

import com.example.ledger.generated.FindBalancesRequest;
import com.example.ledger.generated.FindEntriesRequest;
import com.example.ledger.generated.LedgerGrpc.LedgerBlockingStub;
import com.example.ledger.generated.LedgerReaderGrpc.LedgerReaderBlockingStub;
import com.example.ledger.generated.RecordRequest;
import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.accountbalance.AccountBalance;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.ledgerclient.models.ledger.LedgerRequest;
import io.grpc.StatusRuntimeException;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
public class GrpcLedgerClient implements LedgerClient {

    private final LedgerBlockingStub writer;
    private final LedgerReaderBlockingStub reader;

    @Override
    public LedgerAnswer record(String transferId, LedgerRequest request) {
        RecordRequest message = RequestMapper.toRecord(transferId, request);
        try {
            return ResponseMapper.toAnswer(writer.record(message).getAnswer());
        } catch (StatusRuntimeException failed) {
            log.atDebug().addKeyValue("transfer_id", transferId).log(
                    "The ledger did not answer transfer {}: {}", transferId, failed.getStatus());
            return new LedgerAnswer.NoAnswer(failed.getStatus().getCode().name());
        }
    }

    @Override
    public List<AccountBalance> findBalances(String accountId) {
        return read(() -> ResponseMapper.toBalances(reader.findBalances(
                FindBalancesRequest.newBuilder().setAccountId(accountId).build())));
    }

    @Override
    public List<AccountBalance> findBalancesWithPosted(String accountId) {
        return read(() -> ResponseMapper.toBalances(reader.findBalances(FindBalancesRequest.newBuilder()
                .setAccountId(accountId)
                .setWithPostedAmount(true)
                .build())));
    }

    @Override
    public List<LedgerEntry> findEntries(String accountId, long beforeId) {
        return read(() -> ResponseMapper.toEntries(reader.findEntries(FindEntriesRequest.newBuilder()
                .setAccountId(accountId)
                .setBeforeId(beforeId)
                .build())));
    }

    private static <T> T read(Supplier<T> call) {
        try {
            return call.get();
        } catch (StatusRuntimeException failed) {
            throw switch (failed.getStatus().getCode()) {
                // The ledger answers with these two itself, and says that a repeat cannot help.
                case INVALID_ARGUMENT, INTERNAL -> new LedgerReadFailedException(failed);
                default -> new LedgerUnavailableException(failed);
            };
        }
    }
}
