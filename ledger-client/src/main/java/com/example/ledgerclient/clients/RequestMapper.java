package com.example.ledgerclient.clients;

import com.example.ledger.generated.ConfirmRequest;
import com.example.ledger.generated.Deliver;
import com.example.ledger.generated.OutsideAccount;
import com.example.ledger.generated.Pay;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.Return;
import com.example.ledger.generated.Send;
import com.example.ledgerclient.models.ledger.LedgerRequest;
import com.example.ledgerclient.models.ledger.Receiver;
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import com.example.transfers.models.bank.Bank;
import java.util.List;
import org.jspecify.annotations.Nullable;

final class RequestMapper {

    private static final String PRODUCT = "TRANSFER";

    private RequestMapper() {}

    static ConfirmRequest toConfirm(List<RequestToConfirm> requests) {
        return ConfirmRequest.newBuilder()
                .addAllRequests(requests.stream()
                        .map(asked -> com.example.ledger.generated.RequestToConfirm.newBuilder()
                                .setRequest(toRecord(asked.transferId(), asked.request()))
                                .setCloseIfMissing(asked.closeIfMissing())
                                .build())
                        .toList())
                .build();
    }

    static RecordRequest toRecord(String transferId, LedgerRequest request) {
        RecordRequest.Builder message = RecordRequest.newBuilder().setProduct(PRODUCT).setClientId(transferId);
        switch (request) {
            case LedgerRequest.Pay pay -> message.setPay(Pay.newBuilder()
                    .setSenderAccountId(pay.senderAccountId())
                    .setSentAmount(pay.sentAmount().toPlainString())
                    .setFee(pay.fee().toPlainString())
                    .setSenderCurrency(pay.senderCurrency().name())
                    .setReceiverAccountId(pay.receiverAccountId())
                    .setReceivedAmount(pay.receivedAmount().toPlainString())
                    .setReceiverCurrency(pay.receiverCurrency().name()));
            case LedgerRequest.Send send -> {
                Send.Builder sent = message.getSendBuilder()
                        .setSenderAccountId(send.senderAccountId())
                        .setSentAmount(send.sentAmount().toPlainString())
                        .setFee(send.fee().toPlainString())
                        .setSenderCurrency(send.senderCurrency().name())
                        .setReceiverCurrency(send.receiverCurrency().name())
                        .setPayingBank(nameOrEmpty(send.payingBank()));
                switch (send.receiver()) {
                    case Receiver.Customer customer -> sent.setReceiverAccountId(customer.accountId());
                    case Receiver.Outside outside -> sent.setReceiverOutside(OutsideAccount.newBuilder()
                            .setName(outside.name())
                            .setBank(outside.bank())
                            .setAccountNumber(outside.accountNumber()));
                }
            }
            case LedgerRequest.Deliver deliver -> message.setDeliver(Deliver.newBuilder()
                    .setReceivedAmount(deliver.receivedAmount().toPlainString())
                    .setReceiverCurrency(deliver.receiverCurrency().name())
                    .setPaidByBank(nameOrEmpty(deliver.payingBank())));
            case LedgerRequest.Return back -> message.setReturn(Return.newBuilder().setAfterDeliver(back.afterDeliver()));
        }
        return message.build();
    }

    private static String nameOrEmpty(@Nullable Bank bank) {
        return bank == null ? "" : bank.name();
    }
}
