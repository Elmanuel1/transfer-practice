package com.example.ledgerreader.services.ledger;

import com.example.ledgerreader.config.ReaderProperties;
import com.example.ledgerreader.models.ledger.LedgerEntry;
import com.example.ledgerreader.repositories.ledger.LedgerRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final LedgerRepository ledgerRepository;
    private final ReaderProperties properties;

    @Override
    public List<LedgerEntry> findEntriesBefore(String accountId, long entryId) {
        return ledgerRepository.findEntriesBefore(accountId, entryId, properties.pageSize());
    }
}
