package com.example.transfers.models.transfer;

import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/** Has a later payment date. The money is already held, so it cannot be short on the day. */
public record ScheduledTransfer(String id, Quote quote) implements HeldTransfer, ReturnableTransfer {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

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
    public TransferOutcome<? extends Transfer> send(BigDecimal exchangeRate, Instant now) {
        BigDecimal limit = order().maxRateChangePercent();
        if (limit == null || !isConverted()) {
            return sendAt(price(), now);
        }
        BigDecimal lowest = price().exchangeRate().multiply(HUNDRED.subtract(limit)).movePointLeft(2);
        BigDecimal received =
                price().receivedCurrency().round(order().amount().multiply(exchangeRate), RoundingMode.DOWN);
        if (exchangeRate.compareTo(lowest) < 0 || received.signum() <= 0) {
            return new TransferOutcome<>(new WaitingTransfer.Return(this, null, now), List.of());
        }
        return sendAt(price().withExchangeRate(exchangeRate).withReceivedAmount(received), now);
    }

    TransferOutcome<CancelledTransfer> cancel() {
        return new TransferOutcome<>(new CancelledTransfer(id, quote), TransferMovement.cancel(this));
    }

    /** Inside, the hold becomes a move. */
    TransferOutcome<CompletedTransfer> complete(Price price) {
        CompletedTransfer completed = new CompletedTransfer(id, quote, price);
        return new TransferOutcome<>(
                completed,
                Stream.concat(TransferMovement.cancel(this).stream(), TransferMovement.move(completed).stream())
                        .toList());
    }

    // A bank gets the held money, so nothing has to move first.
    private TransferOutcome<? extends Transfer> sendAt(Price price, Instant now) {
        if (quote.bank() == null) {
            return new TransferOutcome<>(new WaitingTransfer.DeliverInside(this, price, now), List.of());
        }
        BankTransfer.Pending pending = new BankTransfer.Pending(id, quote, price);
        return new TransferOutcome<>(pending, isRepriced() ? TransferMovement.holdReceived(pending) : List.of());
    }
}
