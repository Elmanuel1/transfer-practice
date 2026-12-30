package com.example.transfers.config;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * The message: which transfer changed, and the request that it waited for then, if any. From the proxy of a bank, it is the
 * status that the payment got.
 */
record WaitingRequest(String id, @JsonProperty("waiting_for") @JsonAlias("status") @Nullable String request) {}
