package com.example.transfers.apis.cancellationrequest;

import com.example.transfers.apis.transfer.TransferResponse;
import com.example.transfers.models.reasoncode.ReasonCodeCatalog;
import com.example.transfers.services.transfer.TransferService;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transfers/{transferId}/cancellation-requests")
@RequiredArgsConstructor
class CancellationRequestController {

    private final TransferService transferService;
    private final ReasonCodeCatalog reasonCodes;

    /** Accepted says that the request is saved. The transfer says what became of it. */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    TransferResponse create(@PathVariable String transferId) {
        return TransferResponse.from(transferService.cancel(transferId, Instant.now()), reasonCodes);
    }
}
