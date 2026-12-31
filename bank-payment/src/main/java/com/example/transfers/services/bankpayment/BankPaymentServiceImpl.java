package com.example.transfers.services.bankpayment;

import com.example.bankclient.clients.BankProxyClient;
import com.example.bankclient.models.payment.CancelledBy;
import com.example.bankclient.models.payment.PaymentAnswer;
import com.example.bankclient.models.returnedpayment.ReturnedPayment;
import com.example.transfers.clients.PaymentOrderMapper;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.BankProxyDidNotAnswerException;
import com.example.transfers.exception.ReturnDoesNotFitException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.bankpayment.BankPayment;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferRow;
import com.example.transfers.models.transfer.WaitingForBank;
import com.example.transfers.repositories.bankpayment.BankPaymentRepository;
import com.example.transfers.services.transfer.TransferService;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class BankPaymentServiceImpl implements BankPaymentService {

    private final BankPaymentRepository bankPaymentRepository;
    private final TransferService transferService;
    private final BankProxyClient bankProxyClient;
    private final Database database;

    @Override
    public void carryOut(String transferId, Instant sendLimit, Instant now) {
        Optional<BankPayment> found = bankPaymentRepository.findWaitingById(transferId);
        if (found.isEmpty()) {
            return;
        }
        WaitingForBank transfer = found.get().transfer();
        if (transfer.isCancelledByCustomer()) {
            Map<String, PaymentAnswer> answers = ask(bankOf(transfer), List.of(transfer), sendLimit);
            saveAnswerOrFail(transfer, Objects.requireNonNull(answers.get(transferId)), now);
            return;
        }
        if (transfer.request() == BankRequest.SEND_TO_BANK && !transfer.since().isBefore(sendLimit)) {
            saveAnswerOrFail(transfer, bankProxyClient.send(bankOf(transfer), PaymentOrderMapper.toOrder(found.get())), now);
        }
    }

    @Override
    public void saveResult(String transferId, Instant now) {
        if (transferService.find(transferId) instanceof WaitingForBank transfer) {
            Map<String, PaymentAnswer> answers = bankProxyClient.find(bankOf(transfer), List.of(transferId));
            saveAnswerOrFail(transfer, Objects.requireNonNull(answers.get(transferId)), now);
        }
    }

    @Override
    public List<WaitingForBank> findWaiting(Bank bank, Instant since, String afterId, int size) {
        return bankPaymentRepository.findWaiting(bank, since, afterId, size);
    }

    @Override
    public Map<String, PaymentAnswer> ask(Bank bank, List<WaitingForBank> waiting, Instant sendLimit) {
        Map<String, PaymentAnswer> answers = new HashMap<>();
        List<String> toFind = waiting.stream()
                .filter(transfer -> transfer.request() == BankRequest.RESULT
                        || !transfer.isCancelledByCustomer() && !transfer.since().isBefore(sendLimit))
                .map(WaitingForBank::id)
                .toList();
        if (!toFind.isEmpty()) {
            answers.putAll(bankProxyClient.find(bank, toFind));
        }
        // A proxy that lost a payment it had sent would cancel it as a new one, and the bank may still pay. So it must be in progress.
        waiting.stream()
                .filter(WaitingForBank::isCancelledByCustomer)
                .filter(transfer -> transfer.request() == BankRequest.SEND_TO_BANK
                        || answers.get(transfer.id()) instanceof PaymentAnswer.InProgress(boolean rejected) && !rejected)
                .forEach(transfer -> answers.put(
                        transfer.id(),
                        bankProxyClient.requestCancellation(
                                bank, transfer.id(), transfer.price().receivedAmount(), transfer.price().receivedCurrency())));
        waiting.stream()
                .filter(transfer -> !answers.containsKey(transfer.id()))
                .forEach(transfer -> answers.put(
                        transfer.id(),
                        bankProxyClient.cancel(bank, transfer.id(), transfer.price().receivedAmount(), transfer.price().receivedCurrency())));
        return answers;
    }

    @Override
    public void saveAnswer(WaitingForBank asked, PaymentAnswer answer, Instant now) {
        switch (answer) {
            case PaymentAnswer.Pending _ when asked.request() == BankRequest.RESULT -> needsPerson(asked, "it did not send the payment");
            case PaymentAnswer.Missing _ when asked.request() == BankRequest.RESULT -> needsPerson(asked, "it does not have the payment");
            case PaymentAnswer.Error(String reason) -> needsPerson(asked, reason);
            case PaymentAnswer.Pending _, PaymentAnswer.NoAnswer _ -> {}
            case PaymentAnswer.Missing _ -> database.inTransaction(tx -> {
                if (transferService.findForUpdate(tx, asked.id()) instanceof WaitingForBank waiting
                        && waiting.request() == BankRequest.SEND_TO_BANK) {
                    // Debezium sends every row that is saved, also one with the same values.
                    transferService.update(tx, waiting);
                    tx.afterCommit(() -> log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                            "The proxy of {} does not have transfer {}, so transfer-consumer sends it again", bankOf(waiting), asked.id()));
                }
            });
            case PaymentAnswer.InProgress(boolean cancellationRejected) ->
                saveChange(asked, waiting -> waiting.sent(cancellationRejected, now));
            case PaymentAnswer.Paid _ -> saveChange(asked, waiting -> waiting.paid(now));
            case PaymentAnswer.NotPaid(String reasonCode) -> saveChange(asked, waiting -> waiting.notPaid(reasonCode, now));
            case PaymentAnswer.Cancelled cancelled when cancelled.cancelledBy() == CancelledBy.CUSTOMER ->
                saveChange(asked, waiting -> waiting.cancelledByCustomer(now));
            case PaymentAnswer.Cancelled cancelled -> saveChange(asked, waiting -> waiting.notPaid(cancelled.reasonCode(), now));
        }
    }

    @Override
    public List<ReturnedPayment> findReturns(Bank bank) {
        return bankProxyClient.findReturns(bank);
    }

    @Override
    public boolean saveReturn(Bank bank, ReturnedPayment returned, Instant now) {
        boolean saved = database.inTransaction((DbTransaction tx) -> {
            Transfer transfer = transferService.findForUpdate(tx, returned.paymentId()).sentThrough(bank);
            if (transfer instanceof WaitingForBank) {
                return false;
            }
            Price price = transfer.price();
            if (price.receivedAmount().compareTo(returned.amount()) != 0 || price.receivedCurrency() != returned.currency()) {
                throw new ReturnDoesNotFitException(
                        transfer.id(), price.receivedAmount(), price.receivedCurrency().name(), returned.amount(), returned.currency().name());
            }
            // The proxy lists a return until it is confirmed, so it can come again.
            if (transfer.returnReceived()) {
                return true;
            }
            transferService.update(tx, transfer.returned(returned.reasonCode(), now));
            tx.afterCommit(() -> log.atInfo().addKeyValue("transfer_id", transfer.id()).log(
                    "The bank {} sent the money of transfer {} back: {}", bank, transfer.id(), returned.reasonCode()));
            return true;
        });
        if (saved) {
            bankProxyClient.confirmReturn(bank, returned.paymentId());
        }
        return saved;
    }

    @Override
    public int countWaiting(BankRequest request, Instant since) {
        return bankPaymentRepository.countWaiting(request, since);
    }

    private void saveAnswerOrFail(WaitingForBank asked, PaymentAnswer answer, Instant now) {
        if (answer instanceof PaymentAnswer.NoAnswer(String cause)) {
            throw new BankProxyDidNotAnswerException(asked.id(), cause);
        }
        saveAnswer(asked, answer, now);
    }

    private void saveChange(WaitingForBank asked, Function<WaitingForBank, Transfer> change) {
        database.inTransaction(tx -> {
            // Another call may have saved a result already, and the customer may have cancelled during this one.
            if (!(transferService.findForUpdate(tx, asked.id()) instanceof WaitingForBank waiting)) {
                return;
            }
            Transfer after = change.apply(waiting);
            // Each row that is saved sends a message, and the message of an open cancellation asks the proxy again.
            if (after.equals(waiting)) {
                return;
            }
            transferService.update(tx, after);
            tx.afterCommit(() -> log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                    "The proxy of {} answered about transfer {}, which waited for {}: next is {}",
                    bankOf(waiting),
                    asked.id(),
                    waiting.request(),
                    TransferRow.from(after).waitingFor()));
        });
    }

    private static Bank bankOf(WaitingForBank transfer) {
        return Objects.requireNonNull(transfer.quote().bank());
    }

    // The proxy gives the same answer to a repeat, so a person has to look. The money stays where it is.
    private static void needsPerson(WaitingForBank asked, String reason) {
        log.atError().addKeyValue("transfer_id", asked.id()).log(
                "The proxy of {} cannot say what became of transfer {}, which waits for {}: {}", bankOf(asked), asked.id(), asked.request(), reason);
    }
}
