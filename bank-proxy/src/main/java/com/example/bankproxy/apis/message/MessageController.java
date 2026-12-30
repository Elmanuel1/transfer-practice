package com.example.bankproxy.apis.message;

import com.example.bankproxy.clients.BankMessageReader;
import com.example.bankproxy.services.payment.PaymentService;
import java.io.IOException;
import java.io.InputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Where the bank reports by itself. It gets 200 only once the message is saved, so that it sends a lost one again. */
@RestController
@RequiredArgsConstructor
class MessageController {

    private final BankMessageReader reader;
    private final PaymentService payments;

    @PostMapping("/bank-messages")
    void receive(@RequestHeader HttpHeaders headers, InputStream body) throws IOException {
        payments.receive(reader.read(headers, body));
    }
}
