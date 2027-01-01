package com.example.bankproxy.apis.payment;

import com.example.bank.generated.BankPaymentsGrpc;
import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.CancelResponse;
import com.example.bank.generated.ConfirmReturnRequest;
import com.example.bank.generated.ConfirmReturnResponse;
import com.example.bank.generated.FindRequest;
import com.example.bank.generated.FindResponse;
import com.example.bank.generated.FindReturnsRequest;
import com.example.bank.generated.FindReturnsResponse;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.RequestCancellationResponse;
import com.example.bank.generated.SendRequest;
import com.example.bank.generated.SendResponse;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.services.payment.PaymentService;
import com.example.bankproxy.services.returnedpayment.ReturnedPaymentService;
import io.grpc.stub.StreamObserver;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class PaymentController extends BankPaymentsGrpc.BankPaymentsImplBase {

    private final PaymentService paymentService;
    private final SendJob sendJob;
    private final CheckJob checkJob;
    private final CancelJob cancelJob;
    private final ReturnedPaymentService returnedPaymentService;

    @Override
    public void send(SendRequest request, StreamObserver<SendResponse> response) {
        response.onNext(ResponseMapper.toSendResponse(paymentService.save(RequestMapper.toOrder(request))));
        response.onCompleted();
        sendJob.start();
    }

    @Override
    public void cancel(CancelRequest request, StreamObserver<CancelResponse> response) {
        response.onNext(ResponseMapper.toCancelResponse(paymentService.requestCancellation(RequestMapper.toOrder(request), CancelledBy.TIME_LIMIT)));
        response.onCompleted();
        checkJob.start();
    }

    @Override
    public void requestCancellation(
            RequestCancellationRequest request, StreamObserver<RequestCancellationResponse> response) {
        response.onNext(ResponseMapper.toRequestCancellationResponse(
                paymentService.requestCancellation(RequestMapper.toOrder(request), CancelledBy.CUSTOMER)));
        response.onCompleted();
        // The bank gets a request only for a payment that was sent. For any other it is asked for the status.
        cancelJob.start();
        checkJob.start();
    }

    @Override
    public void find(FindRequest request, StreamObserver<FindResponse> response) {
        List<PaymentId> ids = RequestMapper.toIds(request);
        response.onNext(ResponseMapper.toFindResponse(ids, paymentService.findAll(ids)));
        response.onCompleted();
    }

    @Override
    public void findReturns(FindReturnsRequest request, StreamObserver<FindReturnsResponse> response) {
        response.onNext(ResponseMapper.toFindReturnsResponse(returnedPaymentService.findUnconfirmed()));
        response.onCompleted();
    }

    @Override
    public void confirmReturn(ConfirmReturnRequest request, StreamObserver<ConfirmReturnResponse> response) {
        returnedPaymentService.confirm(RequestMapper.toId(request));
        response.onNext(ConfirmReturnResponse.getDefaultInstance());
        response.onCompleted();
    }
}
