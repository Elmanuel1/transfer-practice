package com.example.transfers.apis.quote;

import com.example.transfers.config.IdempotencyKey;
import com.example.transfers.services.quote.QuoteService;
import jakarta.validation.Valid;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/quotes")
@RequiredArgsConstructor
class QuoteController {

    private final QuoteService quoteService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    QuoteResponse create(
            @RequestHeader("Idempotency-Key") @IdempotencyKey String idempotencyKey,
            @Valid @RequestBody CreateQuoteRequest request) {
        return QuoteResponse.from(quoteService.create(idempotencyKey, request.toOrder(), Instant.now()));
    }

    @GetMapping("/{id}")
    QuoteResponse find(@PathVariable String id) {
        return QuoteResponse.from(quoteService.find(id));
    }
}
