package com.example.ledgerclient.clients;

import com.example.ledger.generated.ConfirmRequest;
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
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import java.time.DateTimeException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
public class GrpcLedgerClient implements LedgerClient {

    private final LedgerBlockingStub writer;
    private final LedgerReaderBlockingStub reader;
    private final Duration confirmDeadline;

    @Override
    public LedgerAnswer record(String transferId, LedgerRequest request) {
        RecordRequest message = RequestMapper.toRecord(transferId, request);
        try {
            return ResponseMapper.toAnswer(writer.record(message).getAnswer());
        } catch (StatusRuntimeException failed) {
            log.atDebug().addKeyValue("transfer_id", transferId).setCause(failed).log(
                    "The ledger did not answer transfer {}: {}", transferId, failed.getStatus());
            return new LedgerAnswer.NoAnswer(failed.getStatus().getCode().name());
        }
    }

    @Override
    public Map<String, LedgerAnswer> confirm(List<RequestToConfirm> requests) {
        ConfirmRequest message = RequestMapper.toConfirm(requests);
        try {
            return ResponseMapper.toAnswers(
                    requests,
                    writer.withDeadlineAfter(confirmDeadline.toMillis(), TimeUnit.MILLISECONDS).confirm(message));
        } catch (StatusRuntimeException failed) {
            throw new LedgerUnavailableException(failed);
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
            Status status = failed.getStatus();
            // The ledger's own INTERNAL has no cause. One with a cause comes from gRPC, such as for a server that speaks HTTP/1.
            boolean brokenLedger = status.getCode() == Code.INTERNAL && status.getCause() == null;
            if (brokenLedger || status.getCode() == Code.INVALID_ARGUMENT) {
                throw new LedgerReadFailedException(failed);
            }
            throw new LedgerUnavailableException(failed);
        } catch (IllegalArgumentException | DateTimeException unreadable) {
            // Such as a currency that only a newer ledger knows.
            throw new LedgerReadFailedException(unreadable);
        }
    }
}
