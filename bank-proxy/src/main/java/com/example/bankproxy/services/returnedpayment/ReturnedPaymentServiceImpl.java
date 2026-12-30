package com.example.bankproxy.services.returnedpayment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.returnedpayment.ReturnedPayment;
import com.example.bankproxy.repositories.returnedpayment.ReturnedPaymentRepository;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyMark;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class ReturnedPaymentServiceImpl implements ReturnedPaymentService {

    // The same number is in bank.proto.
    private static final int MAX_RETURNS = 100;

    private final Database database;
    private final ReturnedPaymentRepository returns;
    private final StandbyMark mark;

    // As in PaymentServiceImpl.findAll, a read waits for the standby.
    @Override
    public List<ReturnedPayment> findUnconfirmed() {
        return database.inTransaction(tx -> {
            List<ReturnedPayment> found = returns.findUnconfirmed(MAX_RETURNS);
            mark.insert(tx);
            return found;
        });
    }

    @Override
    public void confirm(PaymentId id) {
        database.inTransaction((DbTransaction tx) -> {
            returns.updateConfirmed(tx, id);
        });
    }
}
