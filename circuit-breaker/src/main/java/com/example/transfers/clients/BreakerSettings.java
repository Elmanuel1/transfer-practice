package com.example.transfers.clients;

import java.time.Duration;

/**
 * When a breaker opens, and when it tests the service again.
 *
 * @param calls how many of the last calls count
 * @param failurePercent this share of them without an answer opens the breaker
 * @param testCalls how many calls an open breaker lets through after that time
 * @param openFor how long it stays open. Longer than a call takes, so a call from before it is not taken for a test
 */
public record BreakerSettings(int calls, int failurePercent, int testCalls, Duration openFor) {}
