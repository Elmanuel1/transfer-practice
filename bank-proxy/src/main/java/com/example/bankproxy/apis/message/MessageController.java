package com.example.bankproxy.apis.message;

import com.example.bankproxy.clients.BankMessageReader;
import com.example.bankproxy.services.message.MessageService;
import java.io.IOException;
import java.io.InputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Answers 200 as soon as the message of the bank is saved, because the bank sends any other again. */
@RestController
@RequiredArgsConstructor
class MessageController {

    private final BankMessageReader reader;
    private final MessageService messages;
    private final MessageWorker worker;

    @PostMapping("/bank-messages")
    void receive(@RequestHeader HttpHeaders headers, InputStream body) throws IOException {
        messages.save(reader.read(headers, body));
        worker.start();
    }
}
