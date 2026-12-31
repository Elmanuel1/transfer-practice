package com.example.transfers.apis.account;

import com.example.transfers.services.account.AccountService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
class AccountController {

    private final AccountService accountService;

    @GetMapping("/{id}")
    AccountResponse find(@PathVariable String id) {
        return AccountResponse.from(accountService.findWithPosted(id));
    }

    @GetMapping("/{id}/ledger")
    List<LedgerEntryResponse> findLedger(@PathVariable String id) {
        return accountService.findEntries(id).stream().map(LedgerEntryResponse::from).toList();
    }
}
