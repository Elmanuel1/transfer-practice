package com.example.transfers.apis.transfer;

import com.example.transfers.models.reasoncode.ReasonCodeCatalog;
import com.example.transfers.services.transfer.TransferService;
import jakarta.validation.Valid;
import java.time.InstantSource;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transfers")
@RequiredArgsConstructor
class TransferController {

    private final TransferService transferService;
    private final ReasonCodeCatalog reasonCodes;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TransferResponse create(@Valid @RequestBody CreateTransferRequest request) {
        return TransferResponse.from(transferService.create(request.quoteId(), InstantSource.system()), reasonCodes);
    }

    @GetMapping("/{id}")
    TransferResponse find(@PathVariable String id) {
        return TransferResponse.from(transferService.find(id), reasonCodes);
    }
}
