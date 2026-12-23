package com.example.transfers.clients;

import com.example.transfers.models.exchangerate.ExchangeRate;
import java.time.Instant;
import java.util.List;

public interface ExchangeRateProvider {

    /** Leaves out a rate that cannot be right, so one mistake does not stop the others. */
    List<ExchangeRate> fetchAll(Instant now);
}
