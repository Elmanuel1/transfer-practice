package com.example.transfers.services.quote;

import com.example.transfers.models.account.Account;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.quote.Counterparty;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.QuotePolicy;
import com.example.transfers.models.quote.TransferOrder;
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

    private final QuoteRepository quoteRepository;
    private final AccountService accountService;
    private final ExchangeRateService exchangeRateService;
    private final QuotePolicy policy;

    @Override
    public Quote create(String idempotencyKey, TransferOrder order, Instant now) {
        // A repeat needs no new price, so it also works when there are no rates.
        Optional<Quote> known = quoteRepository.findByAccountIdAndIdempotencyKey(order.accountId(), idempotencyKey);
        if (known.isPresent()) {
            return known.get().replayFor(order);
        }
        Account sender = accountService.find(order.accountId());
        sender.requireCurrency(order.currency());
        TransferOrder routed = order;
        Bank bank = sender.bank();
        if (order.counterparty() instanceof Counterparty.OurAccount(String receiver)) {
            routed = routed.receivedBy(accountService.find(receiver));
            bank = null;
        }
        TransferOrder complete = routed.completed(policy, now);
        Quote quote = new Quote(
                "qt_" + UUID.randomUUID(),
                idempotencyKey,
                bank,
                order,
                complete,
                Price.of(complete, findExchangeRate(complete, now), policy.feeRate()),
                policy.quoteExpiry(now));
        quoteRepository.insert(quote);
        log.info("Created quote {}", quote.id());
        return quote;
    }

    @Override
    public Quote find(String id) {
        return quoteRepository.findById(id);
    }

    @Override
    public BigDecimal findExchangeRate(TransferOrder order, Instant now) {
        Currency from = order.currency();
        Currency to = order.payoutCurrency();
        return from.equals(to) ? BigDecimal.ONE : exchangeRateService.find(from, to, now);
    }
}
