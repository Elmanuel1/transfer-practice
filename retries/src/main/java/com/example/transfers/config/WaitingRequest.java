package com.example.transfers.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/** The message: which transfer changed, and the request that it waited for then, if any. */
record WaitingRequest(String id, @JsonProperty("waiting_for") @Nullable String waitingFor) {}
