package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.Amount;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.Description;
import com.example.ledger.models.ledger.LedgerAccount;
import com.example.ledger.models.ledger.PaymentHistory;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.Product;
import com.example.ledger.models.ledger.RecordedPayment;
import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.RefusedPayment;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LedgerRepositoryImpl implements LedgerRepository {

    private static final RowMapper<LedgerTransaction> TRANSACTION = (row, rowNumber) -> new LedgerTransaction(
            new ClientId(Product.valueOf(row.getString("product")), row.getString("client_id")),
            LedgerAccount.of(row.getString("from_account_id")),
            LedgerAccount.of(row.getString("to_account_id")),
            new Amount(row.getBigDecimal("amount"), Currency.valueOf(row.getString("currency"))),
            person(row, "sender"),
            person(row, "receiver"),
            Currency.valueOf(row.getString("receiver_currency")),
            Optional.ofNullable(row.getString("paying_bank")).map(Bank::valueOf),
            Description.ofDebit(row.getString("description")));

    private final JdbcClient jdbc;

    @Override
    public PaymentHistory findByClientIds(Set<ClientId> clientIds) {
        Map<ClientId, RecordedPayment> payments = jdbc
                .sql(
                        """
                        SELECT t.product, t.client_id, t.from_account_id, t.to_account_id, t.amount, t.currency,
                               t.receiver_currency, t.paying_bank, debit.description, sender.id AS sender_id, sender.kind AS sender_kind,
                               receiver.id AS receiver_id, receiver.kind AS receiver_kind
                        FROM unnest(:products, :clientIds) AS wanted (product, client_id)
                        JOIN ledger_transactions t ON t.product = wanted.product AND t.client_id = wanted.client_id
                        JOIN ledger_entries debit ON debit.ledger_transaction_id = t.id AND debit.account_id = t.from_account_id
                        JOIN ledger_entries credit ON credit.ledger_transaction_id = t.id AND credit.account_id = t.to_account_id
                        JOIN accounts sender ON sender.id = credit.other_account_id
                        JOIN accounts receiver ON receiver.id = debit.other_account_id
                        """)
                .param("products", clientIds.stream().map(id -> id.product().name()).toArray(String[]::new))
                .param("clientIds", clientIds.stream().map(ClientId::id).toArray(String[]::new))
                .query(TRANSACTION)
                .list()
                .stream()
                .collect(Collectors.groupingBy(
                        LedgerTransaction::clientId,
                        Collectors.collectingAndThen(Collectors.toSet(), RecordedPayment::new)));
        Map<ClientId, RefusalReason> refusals = new HashMap<>();
        jdbc.sql(
                        """
                        SELECT r.product, r.client_id, r.reason
                        FROM unnest(:products, :clientIds) AS wanted (product, client_id)
                        JOIN refused_payments r ON r.product = wanted.product AND r.client_id = wanted.client_id
                        """)
                .param("products", clientIds.stream().map(id -> id.product().name()).toArray(String[]::new))
                .param("clientIds", clientIds.stream().map(ClientId::id).toArray(String[]::new))
                .query(row -> {
                    refusals.put(
                            new ClientId(Product.valueOf(row.getString("product")), row.getString("client_id")),
                            RefusalReason.valueOf(row.getString("reason")));
                });
        return new PaymentHistory(payments, refusals);
    }

    @Override
    public void insertTransactions(DbTransaction tx, List<LedgerTransaction> transactions) {
        jdbc.sql(
                        """
                        WITH saved AS (
                            INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency,
                                                             receiver_currency, paying_bank)
                            SELECT product, client_id, from_id, to_id, amount::numeric, currency, receiver_currency, nullif(paying_bank, '')
                            FROM unnest(:products, :clientIds, :from, :to, :amounts, :currencies, :receiverCurrencies, :payingBanks)
                              AS wanted (product, client_id, from_id, to_id, amount, currency, receiver_currency, paying_bank)
                            RETURNING id, product, client_id, from_account_id, to_account_id, amount, currency
                        )
                        INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
                        SELECT saved.id, side.account_id, side.other_id, side.description, side.amount, saved.currency
                        FROM saved
                        JOIN unnest(:products, :clientIds, :from, :to, :senders, :receivers, :debits, :credits)
                          AS wanted (product, client_id, from_id, to_id, sender_id, receiver_id, debit, credit)
                          ON wanted.product = saved.product
                         AND wanted.client_id = saved.client_id
                         AND wanted.from_id = saved.from_account_id
                         AND wanted.to_id = saved.to_account_id
                        CROSS JOIN LATERAL (VALUES (wanted.from_id, wanted.receiver_id, wanted.debit, -saved.amount),
                                                   (wanted.to_id, wanted.sender_id, wanted.credit, saved.amount))
                          AS side (account_id, other_id, description, amount)
                        ORDER BY saved.id, side.amount
                        """)
                .param("products", transactions.stream().map(transaction -> transaction.clientId().product().name()).toArray(String[]::new))
                .param("clientIds", transactions.stream().map(transaction -> transaction.clientId().id()).toArray(String[]::new))
                .param("from", transactions.stream().map(transaction -> transaction.from().id()).toArray(String[]::new))
                .param("to", transactions.stream().map(transaction -> transaction.to().id()).toArray(String[]::new))
                .param("amounts", transactions.stream().map(transaction -> transaction.amount().value().toPlainString()).toArray(String[]::new))
                .param("currencies", transactions.stream().map(transaction -> transaction.amount().currency().name()).toArray(String[]::new))
                .param("receiverCurrencies", transactions.stream().map(transaction -> transaction.receiverCurrency().name()).toArray(String[]::new))
                .param("payingBanks", transactions.stream().map(transaction -> transaction.payingBank().map(Bank::name).orElse("")).toArray(String[]::new))
                .param("senders", transactions.stream().map(transaction -> transaction.sender().id()).toArray(String[]::new))
                .param("receivers", transactions.stream().map(transaction -> transaction.receiver().id()).toArray(String[]::new))
                .param("debits", transactions.stream().map(transaction -> transaction.description().getDebit()).toArray(String[]::new))
                .param("credits", transactions.stream().map(transaction -> transaction.description().getCredit()).toArray(String[]::new))
                .update();
    }

    @Override
    public void insertRefusals(DbTransaction tx, List<RefusedPayment> refusals) {
        jdbc.sql(
                        """
                        INSERT INTO refused_payments (product, client_id, reason)
                        SELECT * FROM unnest(:products, :clientIds, :reasons)
                        """)
                .param("products", refusals.stream().map(refusal -> refusal.clientId().product().name()).toArray(String[]::new))
                .param("clientIds", refusals.stream().map(refusal -> refusal.clientId().id()).toArray(String[]::new))
                .param("reasons", refusals.stream().map(refusal -> refusal.reason().name()).toArray(String[]::new))
                .update();
    }

    @Override
    public void insertMark(DbTransaction tx) {
        jdbc.sql("SELECT pg_logical_emit_message(true, 'ledger', '')").query(row -> {});
    }

    private static LedgerAccount person(ResultSet row, String side) throws SQLException {
        String id = row.getString(side + "_id");
        return row.getString(side + "_kind").equals("OUTSIDE") ? new LedgerAccount.Outside(id) : LedgerAccount.of(id);
    }
}
