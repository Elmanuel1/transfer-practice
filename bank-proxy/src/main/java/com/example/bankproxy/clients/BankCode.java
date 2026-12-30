package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.PaymentId;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/** A code comes from outside, so it can hold anything. */
@Slf4j
final class BankCode {

    private static final int LONGEST = 40;
    /** The form of a reason in the ISO 20022 lists, and all that the table can save. */
    private static final Pattern REASON = Pattern.compile("[A-Z0-9]{4}");

    private BankCode() {}

    static @Nullable String knownReason(@Nullable String reason, PaymentId id) {
        if (reason == null || REASON.matcher(reason).matches()) {
            return reason;
        }
        log.atError()
                .addKeyValue("transfer_id", id.value())
                .log("The bank gave the unknown reason {} for payment {}, so it is saved without one", printable(reason), id);
        return null;
    }

    static void logUnknown(PaymentId id, String code) {
        log.atError()
                .addKeyValue("transfer_id", id.value())
                .log("The bank answered with the unknown code {} about payment {}. It counts as in progress", printable(code), id);
    }

    static String printable(String code) {
        return code.substring(0, Math.min(code.length(), LONGEST)).replaceAll("[^A-Za-z0-9_-]", "?");
    }
}
