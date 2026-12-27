package com.example.bankclient.clients;

import com.example.bank.generated.BankPaymentsGrpc.BankPaymentsBlockingStub;
import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.ConfirmReturnRequest;
import com.example.bank.generated.FindRequest;
import com.example.bank.generated.FindReturnsRequest;
import com.example.bank.generated.Payment;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.SendRequest;
import com.example.bankclient.exception.BankProxyFailedException;
import com.example.bankclient.models.payment.PaymentAnswer;
import com.example.bankclient.models.payment.PaymentOrder;
import com.example.bankclient.models.returnedpayment.ReturnedPayment;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.grpc.StatusRuntimeException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
public class GrpcBankProxyClient implements BankProxyClient {

    private final Map<Bank, BankConnection> connections;
    private final Duration listDeadline;

    @Override
    public PaymentAnswer send(Bank bank, PaymentOrder payment) {
        SendRequest request = RequestMapper.toSend(payment);
        return ask(bank, payment.id(), proxy -> proxy.send(request).getPayment());
    }

    @Override
    public PaymentAnswer cancel(Bank bank, String paymentId, BigDecimal amount, Currency currency) {
        CancelRequest request = RequestMapper.toCancel(paymentId, amount, currency);
        return ask(bank, paymentId, proxy -> proxy.cancel(request).getPayment());
    }

    @Override
    public PaymentAnswer requestCancellation(Bank bank, String paymentId, BigDecimal amount, Currency currency) {
        RequestCancellationRequest request = RequestMapper.toRequestCancellation(paymentId, amount, currency);
        return ask(bank, paymentId, proxy -> proxy.requestCancellation(request).getPayment());
    }

    @Override
    public Map<String, PaymentAnswer> find(Bank bank, List<String> paymentIds) {
        FindRequest request = FindRequest.newBuilder().addAllPaymentIds(paymentIds).build();
        return callOrFail(bank, proxy -> ResponseMapper.toAnswers(paymentIds, withListDeadline(proxy).find(request)));
    }

    @Override
    public List<ReturnedPayment> findReturns(Bank bank) {
        return callOrFail(bank, proxy -> ResponseMapper.toReturns(withListDeadline(proxy).findReturns(FindReturnsRequest.getDefaultInstance())));
    }

    @Override
    public void confirmReturn(Bank bank, String paymentId) {
        ConfirmReturnRequest request =
                ConfirmReturnRequest.newBuilder().setPaymentId(paymentId).build();
        callOrFail(bank, proxy -> proxy.confirmReturn(request));
    }

    private PaymentAnswer ask(Bank bank, String paymentId, Function<BankPaymentsBlockingStub, Payment> call) {
        BankConnection connection = Objects.requireNonNull(connections.get(bank));
        try {
            return ResponseMapper.toAnswer(connection.breaker().call(() -> call.apply(connection.proxy())));
        } catch (CallNotPermittedException open) {
            return new PaymentAnswer.NoAnswer("BREAKER_OPEN");
        } catch (StatusRuntimeException failed) {
            String code = failed.getStatus().getCode().name();
            log.atDebug().addKeyValue("transfer_id", paymentId).log(
                    "The proxy of {} did not do the call for transfer {}: {}", bank, paymentId, failed.getStatus());
            return BankConnection.gotNoAnswer(failed) ? new PaymentAnswer.NoAnswer(code) : new PaymentAnswer.Error(code);
        }
    }

    private BankPaymentsBlockingStub withListDeadline(BankPaymentsBlockingStub proxy) {
        return proxy.withDeadlineAfter(listDeadline.toMillis(), TimeUnit.MILLISECONDS);
    }

    private <T> T callOrFail(Bank bank, Function<BankPaymentsBlockingStub, T> call) {
        BankConnection connection = Objects.requireNonNull(connections.get(bank));
        try {
            return connection.breaker().call(() -> call.apply(connection.proxy()));
            // The last one is for a return with a currency or a number that only a newer proxy knows.
        } catch (CallNotPermittedException | StatusRuntimeException | IllegalArgumentException failed) {
            throw new BankProxyFailedException(bank, failed);
        }
    }
}
