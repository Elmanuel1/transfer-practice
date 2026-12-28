package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.ConfirmRequest;
import com.example.ledger.generated.Deliver;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.RequestToConfirm;
import com.example.ledger.models.ledger.Amount;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerQuestion;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.Product;
import com.example.transfers.exception.TooManyDecimalsException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.Optional;

/** Maps requests that already keep the rules in ledger.proto. */
final class LedgerRequestMapper {

    // The same number is in ledger.proto.
    static final int MAX_TO_CONFIRM = 100;

    private LedgerRequestMapper() {}

    static void requireNotTooMany(ConfirmRequest call) {
        if (call.getRequestsCount() > MAX_TO_CONFIRM) {
            throw new InvalidLedgerRequestException(Field.REQUESTS_TO_CONFIRM, String.valueOf(call.getRequestsCount()));
        }
    }

    static LedgerQuestion toQuestion(RequestToConfirm asked) {
        return new LedgerQuestion.ToConfirm(toRequest(asked.getRequest()), asked.getCloseIfMissing());
    }

    static LedgerRequest toRequest(RecordRequest request) {
        ClientId id = new ClientId(
                Product.valueOf(request.getProduct()),
                request.getClientId());
        return switch (request.getRequestCase()) {
            case PAY -> PayMapper.toPay(id, request.getPay());
            case SEND -> SendMapper.toSend(id, request.getSend());
            case DELIVER -> {
                Deliver deliver = request.getDeliver();
                yield new LedgerRequest.Deliver(
                        id,
                        toAmount(deliver.getReceivedAmount(), Currency.valueOf(deliver.getReceiverCurrency())),
                        Optional.of(deliver.getPaidByBank())
                                .filter(bank -> !bank.isEmpty())
                                .map(Bank::valueOf));
            }
            case RETURN -> new LedgerRequest.Return(id, request.getReturn().getAfterDeliver());
            case REQUEST_NOT_SET -> throw new InvalidLedgerRequestException(Field.REQUEST, id.id());
        };
    }

    static Amount toAmount(String value, Currency currency) {
        try {
            return new Amount(currency.exact(new BigDecimal(value)), currency);
        } catch (TooManyDecimalsException wrong) {
            throw new InvalidLedgerRequestException(Field.AMOUNT, value, wrong);
        }
    }
}
