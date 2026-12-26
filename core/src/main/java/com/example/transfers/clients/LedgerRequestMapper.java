package com.example.transfers.clients;

import com.example.ledgerclient.models.ledger.LedgerRequest;
import com.example.ledgerclient.models.ledger.Receiver;
import com.example.transfers.models.quote.Counterparty;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.TransferOrder;
import com.example.transfers.models.transfer.BankTransfer;
import com.example.transfers.models.transfer.FirstRequest;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.util.Objects;

/** Says what a waiting transfer asks the ledger to do. */
public final class LedgerRequestMapper {

    private LedgerRequestMapper() {}

    public static LedgerRequest toRequest(WaitingTransfer transfer) {
        TransferOrder order = transfer.order();
        Price price = transfer.price();
        return switch (transfer) {
            case FirstRequest.Pay ignored -> new LedgerRequest.Pay(
                    order.accountId(),
                    order.amount(),
                    price.fee(),
                    order.currency(),
                    // Only a transfer inside is paid at once.
                    ((Counterparty.OurAccount) order.counterparty()).accountId(),
                    price.receivedAmount(),
                    price.receivedCurrency());
            case FirstRequest.Send ignored -> new LedgerRequest.Send(
                    order.accountId(),
                    order.amount(),
                    price.fee(),
                    order.currency(),
                    switch (order.counterparty()) {
                        case Counterparty.OurAccount(String accountId) -> new Receiver.Customer(accountId);
                        // The ledger refuses an empty part with an error, and the transfer keeps waiting.
                        case Counterparty.Outside(String name, String accountNumber, String bank) -> new Receiver.Outside(
                                name, Objects.requireNonNullElse(bank, ""), Objects.requireNonNullElse(accountNumber, ""));
                    },
                    price.receivedCurrency(),
                    transfer.quote().bank());
            case WaitingTransfer.DeliverInside ignored -> toDeliver(transfer);
            case WaitingTransfer.Deliver ignored -> toDeliver(transfer);
            case WaitingTransfer.Return back -> new LedgerRequest.Return(back.before() instanceof BankTransfer.Settled);
        };
    }

    private static LedgerRequest toDeliver(WaitingTransfer transfer) {
        Price price = transfer.price();
        return new LedgerRequest.Deliver(price.receivedAmount(), price.receivedCurrency(), transfer.quote().bank());
    }
}
