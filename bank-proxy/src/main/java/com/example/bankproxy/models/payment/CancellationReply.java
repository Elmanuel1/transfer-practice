package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What came back when the bank was asked to cancel a payment. */
public sealed interface CancellationReply {

    record Answered(CancellationAnswer answer) implements CancellationReply {}

    /** A code that the translator does not know. It is never taken as cancelled or refused. */
    record UnknownCode(String code) implements CancellationReply {}

    /** The bank may have the request or not. */
    record NoAnswer() implements CancellationReply {}

    /** The code, when the message got another answer before. Otherwise null. */
    default @Nullable String contradiction(@Nullable CancellationRequest request, CancellationMessage message) {
        return request != null && this instanceof Answered(CancellationAnswer answer) && request.contradicts(message, answer)
                ? answer.code().name()
                : null;
    }

    static CancellationReply of(CancellationAnswer.Code code, @Nullable String reasonCode) {
        return new Answered(new CancellationAnswer(code, reasonCode));
    }
}
