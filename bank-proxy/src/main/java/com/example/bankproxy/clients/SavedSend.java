package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.transfers.database.Committed;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;

/** A send that is saved, so after a crash everyone knows that the bank may have the payment. It can be used once. */
@RequiredArgsConstructor
public final class SavedSend {

    private final Committed<ClaimedPayment> committed;
    private final AtomicBoolean used = new AtomicBoolean();

    public ClaimedPayment claimed() {
        return committed.value();
    }

    /** Empty when it was used, or saved too long ago: by then, another instance may work on the payment. */
    Optional<PaymentOrder> use(Duration validFor) {
        if (committed.age().compareTo(validFor) > 0 || !used.compareAndSet(false, true)) {
            return Optional.empty();
        }
        return Optional.of(claimed().payment().order());
    }
}
