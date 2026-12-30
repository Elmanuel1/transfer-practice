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
import com.example.transfers.apis.request.RequestValidator;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.util.Optional;

final class LedgerRequestMapper {

    // The same number is in ledger.proto.
    static final int MAX_TO_CONFIRM = 100;

    static final RequestValidator<Field> VALIDATOR = new RequestValidator<>(InvalidLedgerRequestException::new);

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
                VALIDATOR.oneOf(Field.PRODUCT, Product.values(), request.getProduct()),
                VALIDATOR.id(Field.CLIENT_ID, request.getClientId()));
        return switch (request.getRequestCase()) {
            case PAY -> PayMapper.toPay(id, request.getPay());
            case SEND -> SendMapper.toSend(id, request.getSend());
            case DELIVER -> {
                Deliver deliver = request.getDeliver();
                yield new LedgerRequest.Deliver(
                        id,
                        toAmount(deliver.getReceivedAmount(), toCurrency(deliver.getReceiverCurrency())),
                        Optional.of(deliver.getPaidByBank())
                                .filter(bank -> !bank.isEmpty())
                                .map(bank -> VALIDATOR.oneOf(Field.BANK, Bank.values(), bank)));
            }
            case RETURN -> new LedgerRequest.Return(id, request.getReturn().getAfterDeliver());
            case REQUEST_NOT_SET -> throw new InvalidLedgerRequestException(Field.REQUEST, id.id());
        };
    }

    static Currency toCurrency(String value) {
        return VALIDATOR.oneOf(Field.CURRENCY, Currency.values(), value);
    }

    static Amount toAmount(String value, Currency currency) {
        return new Amount(VALIDATOR.amount(Field.AMOUNT, value, currency), currency);
    }
}
