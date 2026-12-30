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

    private final PaymentService payments;
    private final PaymentWorker worker;
    private final ReturnedPaymentService returns;

    @Override
    public void send(SendRequest request, StreamObserver<SendResponse> response) {
        response.onNext(ResponseMapper.toSendResponse(payments.save(RequestMapper.toOrder(request))));
        response.onCompleted();
        worker.startCreditTransfers();
    }

    @Override
    public void cancel(CancelRequest request, StreamObserver<CancelResponse> response) {
        response.onNext(ResponseMapper.toCancelResponse(payments.requestCancellation(RequestMapper.toOrder(request), CancelledBy.TIME_LIMIT)));
        response.onCompleted();
        worker.startFollowUpRequests();
    }

    @Override
    public void requestCancellation(
            RequestCancellationRequest request, StreamObserver<RequestCancellationResponse> response) {
        response.onNext(ResponseMapper.toRequestCancellationResponse(
                payments.requestCancellation(RequestMapper.toOrder(request), CancelledBy.CUSTOMER)));
        response.onCompleted();
        worker.startFollowUpRequests();
    }

    @Override
    public void find(FindRequest request, StreamObserver<FindResponse> response) {
        List<PaymentId> ids = RequestMapper.toIds(request);
        response.onNext(ResponseMapper.toFindResponse(ids, payments.findAll(ids)));
        response.onCompleted();
    }

    @Override
    public void findReturns(FindReturnsRequest request, StreamObserver<FindReturnsResponse> response) {
        response.onNext(ResponseMapper.toFindReturnsResponse(returns.findUnconfirmed()));
        response.onCompleted();
    }

    @Override
    public void confirmReturn(ConfirmReturnRequest request, StreamObserver<ConfirmReturnResponse> response) {
        returns.confirm(RequestMapper.toId(request));
        response.onNext(ConfirmReturnResponse.getDefaultInstance());
        response.onCompleted();
    }
}
