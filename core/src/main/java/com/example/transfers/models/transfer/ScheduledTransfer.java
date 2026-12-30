package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import lombok.With;
import org.jspecify.annotations.Nullable;

/** Has a later payment date. The money already left the account of the sender, so it cannot be short on the day. */
public record ScheduledTransfer(String id, Quote quote, @With @Nullable Cancellation cancellation)
        implements HeldTransfer, ReturnableTransfer {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    ScheduledTransfer(String id, Quote quote) {
        this(id, quote, null);
    }

    @Override
    public Price price() {
        return quote.price();
    }

    @Override
    public TransferStatus status() {
        return TransferStatus.SCHEDULED;
    }

    /** The customer set a limit, so the rate of the payment date counts. Otherwise the price of the quote stays fixed. */
    public boolean isRepriced() {
        return order().maxRateChangePercent() != null && isConverted();
    }

    /**
     * The payment date has come. The rate is the one of today. It counts only when this transfer is repriced. The price
     * is decided here, once: what the transfer waits for keeps it.
     */
    public Transfer send(BigDecimal exchangeRate, Instant now) {
        BigDecimal limit = order().maxRateChangePercent();
        if (limit == null || !isConverted()) {
            return sendAt(price(), now);
        }
        BigDecimal lowest = price().exchangeRate().multiply(HUNDRED.subtract(limit)).movePointLeft(2);
        BigDecimal received =
                price().receivedCurrency().round(order().amount().multiply(exchangeRate), RoundingMode.DOWN);
        if (exchangeRate.compareTo(lowest) < 0 || received.signum() <= 0) {
            return new WaitingTransfer.Return(this, null, now);
        }
        return sendAt(price().withExchangeRate(exchangeRate).withReceivedAmount(received), now);
    }

    /** No bank has heard of it, so nobody has to be asked. */
    @Override
    public WaitingTransfer.Return cancel(Instant now) {
        return new WaitingTransfer.Return(withCancellation(Cancellation.REQUESTED), null, now);
    }

    CancelledTransfer giveBack() {
        return new CancelledTransfer(id, quote, cancellation);
    }

    CompletedTransfer complete(Price price) {
        return new CompletedTransfer(id, quote, price, cancellation);
    }

    // Through a bank the ledger has nothing to do yet: the money is in transit already, and the bank gets the payment now.
    private Transfer sendAt(Price price, Instant now) {
        if (quote.bank() == null) {
            return new WaitingTransfer.DeliverInside(this, price, now);
        }
        return new WaitingForBank(
                new BankTransfer.InProgress(id, quote, price, cancellation), BankRequest.SEND_TO_BANK, now);
    }
}
