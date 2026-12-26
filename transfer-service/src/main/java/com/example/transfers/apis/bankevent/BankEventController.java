package com.example.transfers.apis.bankevent;

import com.example.transfers.services.bankevent.BankEventService;
import jakarta.validation.Valid;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** One address per bank: each has its own format, and later its own signature to check. */
@RestController
@RequestMapping("/bank-events")
@RequiredArgsConstructor
class BankEventController {

    private final BankEventService events;

    @PostMapping
    void receiveFromPartner(@Valid @RequestBody PartnerBankEventRequest request) {
        receive(request);
    }

    @PostMapping("/north")
    void receiveFromNorth(@Valid @RequestBody NorthBankEventRequest request) {
        receive(request);
    }

    private void receive(BankEventRequest request) {
        request.toEvent().ifPresent(event -> events.receive(event, Instant.now()));
    }
}
