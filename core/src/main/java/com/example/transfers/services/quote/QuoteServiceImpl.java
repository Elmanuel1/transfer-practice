package com.example.transfers.services.quote;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.quote.Counterparty;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import com.example.transfers.models.quote.TransferRules;
import com.example.transfers.repositories.quote.QuoteRepository;
import com.example.transfers.services.account.AccountService;
import com.example.transfers.services.exchangerate.ExchangeRateService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class QuoteServiceImpl implements QuoteService {

    private final QuoteRepository quotes;
    private final AccountService accounts;
    private final ExchangeRateService rates;
    private final TransferRules rules;

    @Override
    public Quote create(String idempotencyKey, TransferOrder order, Instant now) {
        // A repeat needs no new price, so it also works when there are no rates.
        Optional<Quote> known = quotes.findByAccountIdAndIdempotencyKey(order.accountId(), idempotencyKey);
        if (known.isPresent()) {
            return known.get().replayFor(order);
        }
        Account sender = accounts.find(order.accountId());
        sender.requireCurrency(order.currency());
        TransferOrder routed = order;
        Bank bank = sender.bank();
        if (order.counterparty() instanceof Counterparty.OurAccount(String receiver)) {
            routed = routed.receivedBy(accounts.find(receiver));
            bank = null;
        }
        TransferOrder complete = routed.completed(rules, now);
        Quote quote = new Quote(
                "qt_" + UUID.randomUUID(),
                idempotencyKey,
                bank,
                complete,
                order.omittedFields(),
                Price.of(complete, findExchangeRate(complete, now), rules.feeRate()),
                rules.quoteExpiry(now));
        quotes.insert(quote);
        log.info("Created quote {}", quote.id());
        return quote;
    }

    @Override
    public Quote find(String id) {
        return quotes.findById(id);
    }

    @Override
    public Quote findForUpdate(DbTransaction tx, String id) {
        return quotes.findByIdForUpdate(tx, id);
    }

    @Override
    public BigDecimal findExchangeRate(TransferOrder order, Instant now) {
        Currency from = order.currency();
        Currency to = order.payoutCurrency();
        return from.equals(to) ? BigDecimal.ONE : rates.find(from, to, now);
    }
}
