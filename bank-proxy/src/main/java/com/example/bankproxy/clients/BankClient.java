package com.example.bankproxy.clients;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.models.payment.CancellationAnswer;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StatusReply;
import com.example.transfers.clients.BreakerConfig;
import com.example.transfers.clients.ServiceBreaker;
import com.example.transfers.config.Metrics;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.lang.CheckReturnValue;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Calls the bank. A call that fails or takes too long is an answer too: the bank may have the payment or not. */
@Slf4j
@Component
@CheckReturnValue
public class BankClient {

    private static final int LONGEST_BODY = 64 * 1024;

    private final BankTranslator translator;
    private final RestClient http;
    private final Duration sendValidFor;
    private final ServiceBreaker breaker;
    private final PaymentLog paymentLog;
    private final Metrics metrics;

    public BankClient(BankTranslator translator, BankProxyProperties properties, PaymentLog paymentLog, Metrics metrics) {
        this.translator = translator;
        this.paymentLog = paymentLog;
        this.metrics = metrics;
        sendValidFor = properties.sendValidFor();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build());
        requests.setReadTimeout(properties.answerTimeout());
        http = RestClient.builder()
                .baseUrl(properties.url())
                .requestFactory(requests)
                .build();
        BankProxyProperties.Breaker limits = properties.breaker();
        breaker = new ServiceBreaker(
                "bank",
                properties.url().getHost(),
                new BreakerConfig(limits.calls(), limits.failurePercent(), limits.testCalls(), limits.openFor()),
                settings -> settings.recordResult(reply -> reply instanceof SendReply.NoAnswer
                        || reply instanceof StatusReply.NoAnswer
                        || reply instanceof CancellationReply.NoAnswer),
                metrics);
    }

    /** Takes work that needs a call to the bank for each piece. Empty when there is none, or the bank is down and not called. */
    public <T> List<T> takeWork(int limit, IntFunction<List<T>> take) {
        return breaker.takeWork(limit, take);
    }

    public boolean isDown() {
        return breaker.isOpen();
    }

    public SendReply send(SavedSend send) {
        PaymentOrder order = send.claimed().payment().order();
        SendReply noAnswer = new SendReply.NoAnswer();
        Optional<PaymentInstruction> instruction = send.use(sendValidFor);
        if (instruction.isEmpty()) {
            breaker.releasePermission();
            return noAnswer;
        }
        paymentLog.send(order.id(), send.claimed().payment().count().sends());
        SendReply reply = callAndMeasure(
                "send",
                noAnswer,
                () -> call(order, null, translator.toSend(order, instruction.get()), translator::readSendReply, noAnswer));
        if (reply instanceof SendReply.UnknownCode unknown) {
            BankCode.logUnknown(order.id(), unknown.code());
        }
        return reply;
    }

    public StatusReply findStatus(PaymentOrder order) {
        StatusReply noAnswer = new StatusReply.NoAnswer();
        StatusReply reply = callAndMeasure(
                "find_status",
                noAnswer,
                () -> call(order, null, translator.toStatusRequest(order.id()), translator::readStatusReply, noAnswer));
        if (reply instanceof StatusReply.UnknownCode unknown) {
            BankCode.logUnknown(order.id(), unknown.code());
        }
        return reply instanceof StatusReply.Failed(String reason) ? new StatusReply.Failed(BankCode.knownReason(reason, order.id())) : reply;
    }

    public CancellationReply requestCancellation(PaymentOrder order, CancellationMessage message) {
        CancellationReply noAnswer = new CancellationReply.NoAnswer();
        CancellationReply reply = callAndMeasure(
                "request_cancellation",
                noAnswer,
                () -> call(order, message, translator.toCancellationRequest(order, message), translator::readCancellationReply, noAnswer));
        if (reply instanceof CancellationReply.UnknownCode unknown) {
            BankCode.logUnknown(order.id(), unknown.code());
        }
        return reply instanceof CancellationReply.Answered(CancellationAnswer(var code, String reason))
                ? CancellationReply.of(code, BankCode.knownReason(reason, order.id()))
                : reply;
    }

    private <R> R callAndMeasure(String name, R noAnswer, Supplier<R> call) {
        long start = System.nanoTime();
        R reply = breaker.callPermitted(call);
        metrics.timer("bank.calls", "Time of a call to the bank", "call", name, "result", reply.equals(noAnswer) ? "no_answer" : "answered")
                .record(Duration.ofNanos(System.nanoTime() - start));
        return reply;
    }

    private <R> R call(
            PaymentOrder order,
            @Nullable CancellationMessage message,
            BankRequest request,
            Function<BankResponse, R> read,
            R noAnswer) {
        PaymentId id = order.id();
        try {
            BankResponse response = http.method(HttpMethod.valueOf(request.method()))
                    .uri(request.path())
                    .headers(headers -> request.headers().forEach(headers::set))
                    .body(request.body())
                    .exchangeForRequiredValue((sent, received) -> new BankResponse(
                            received.getStatusCode().value(),
                            new String(received.getBody().readNBytes(LONGEST_BODY), StandardCharsets.UTF_8)));
            if (!translator.readReference(response).fits(order, message)) {
                paymentLog.rejectAnswer(id, "got an answer about another payment or another amount, so it does not count");
                return noAnswer;
            }
            R reply = read.apply(response);
            if (reply.equals(noAnswer)) {
                log.atWarn()
                        .addKeyValue("transfer_id", id.value())
                        .log("The bank answered with HTTP status {} about payment {}, and not what became of it", response.status(), id);
            }
            return reply;
        } catch (RestClientException failed) {
            log.atWarn().addKeyValue("transfer_id", id.value()).setCause(failed).log("No answer of the bank about payment {}", id);
            return noAnswer;
        }
    }
}
