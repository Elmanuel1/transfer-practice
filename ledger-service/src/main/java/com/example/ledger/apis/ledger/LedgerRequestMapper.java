package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.Deliver;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerRequest;
import java.util.Optional;

final class LedgerRequestMapper {

    private LedgerRequestMapper() {}

    static LedgerRequest toRequest(RecordRequest request) {
        ClientId id = new ClientId(Require.product(request.getProduct()), Require.id(Field.CLIENT_ID, request.getClientId()));
        return switch (request.getRequestCase()) {
            case PAY -> PayMapper.toPay(id, request.getPay());
            case SEND -> SendMapper.toSend(id, request.getSend());
            case DELIVER -> {
                Deliver deliver = request.getDeliver();
                yield new LedgerRequest.Deliver(
                        id,
                        Require.amount(deliver.getReceivedAmount(), Require.currency(deliver.getReceiverCurrency())),
                        Optional.of(deliver.getPaidByBank())
                                .filter(bank -> !bank.isEmpty())
                                .map(Require::bank));
            }
            case RETURN -> new LedgerRequest.Return(id, request.getReturn().getAfterDeliver());
            case REQUEST_NOT_SET -> throw new InvalidLedgerRequestException(Field.REQUEST, id.id());
        };
    }
}
