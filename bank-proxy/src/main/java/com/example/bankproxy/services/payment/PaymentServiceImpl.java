package com.example.bankproxy.services.payment;

import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.repositories.payment.PaymentRepository;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class PaymentServiceImpl implements PaymentService {

    private final Database database;
    private final PaymentRepository payments;

    @Override
    public Payment save(PaymentOrder order) {
        Payment.Pending payment = new Payment.Pending(order);
        boolean isNew = database.inTransaction((DbTransaction tx) -> payments.insert(tx, payment));
        if (isNew) {
            log.info("Payment {} of {} {} is saved", order.id(), order.amount(), order.currency());
            return payment;
        }
        Payment existing = findAll(List.of(order.id())).getFirst();
        existing.order().requireSameMoney(order);
        return existing;
    }

    // After a restart, PostgreSQL shows a commit that the standby does not have yet. So a read waits for the standby too.
    @Override
    public List<Payment> findAll(List<PaymentId> ids) {
        return database.inTransaction(tx -> {
            List<Payment> found = payments.findAll(ids);
            payments.insertMark(tx);
            return found;
        });
    }
}
