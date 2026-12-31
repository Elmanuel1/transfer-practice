package com.example.bankproxy.services.returnedpayment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.returnedpayment.ReturnedPayment;
import com.example.bankproxy.repositories.returnedpayment.ReturnedPaymentRepository;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyWait;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class ReturnedPaymentServiceImpl implements ReturnedPaymentService {

    // The same number is in bank.proto.
    private static final int MAX_RETURNS = 100;

    private final Database database;
    private final ReturnedPaymentRepository returnedPaymentRepository;
    private final StandbyWait standby;

    // As in PaymentServiceImpl.findAll, a read waits for the standby.
    @Override
    public List<ReturnedPayment> findUnconfirmed() {
        return database.inTransaction(tx -> {
            List<ReturnedPayment> found = returnedPaymentRepository.findUnconfirmed(MAX_RETURNS);
            standby.waitAtCommit(tx);
            return found;
        });
    }

    @Override
    public void confirm(PaymentId id) {
        database.inTransaction((DbTransaction tx) -> {
            returnedPaymentRepository.updateConfirmed(tx, id);
        });
    }
}
