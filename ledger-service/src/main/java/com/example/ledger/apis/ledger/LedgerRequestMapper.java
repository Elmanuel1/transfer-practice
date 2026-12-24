package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.HoldPayout;
import com.example.ledger.generated.HoldSent;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.transfers.models.currency.Currency;

final class LedgerRequestMapper {

    private LedgerRequestMapper() {}

    static LedgerRequest toRequest(RecordRequest request) {
        String id = Require.id(Field.TRANSFER_ID, request.getTransferId());
        return switch (request.getRequestCase()) {
            case HOLD -> new LedgerRequest.Hold(id, PaymentMapper.toPayment(request.getHold()));
            case HOLD_SENT -> {
                HoldSent sent = request.getHoldSent();
                Currency currency = Require.currency(sent.getSenderCurrency());
                yield new LedgerRequest.HoldSent(
                        id,
                        Require.id(Field.SENDER_ACCOUNT_ID, sent.getSenderAccountId()),
                        Require.amount(sent.getSentAmount(), currency),
                        Require.amountOrZero(sent.getFee(), currency),
                        currency);
            }
            case HOLD_PAYOUT -> {
                HoldPayout payout = request.getHoldPayout();
                Currency currency = Require.currency(payout.getReceiverCurrency());
                yield new LedgerRequest.HoldPayout(
                        id,
                        Require.bank(payout.getReceiverBank()),
                        Require.amount(payout.getReceivedAmount(), currency),
                        currency);
            }
            case PAY -> new LedgerRequest.Pay(id, PaymentMapper.toPayment(request.getPay()));
            case PAY_HELD -> new LedgerRequest.PayHeld(id, PaymentMapper.toPayment(request.getPayHeld()));
            case POST -> new LedgerRequest.Post(id);
            case CANCEL -> new LedgerRequest.Cancel(id);
            case REVERSE -> new LedgerRequest.Reverse(id);
            case REQUEST_NOT_SET -> throw new InvalidLedgerRequestException(Field.REQUEST, id);
        };
    }
}
