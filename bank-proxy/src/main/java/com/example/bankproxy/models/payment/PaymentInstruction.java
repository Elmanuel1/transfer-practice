package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** Who pays whom. */
public record PaymentInstruction(Sender sender, Receiver receiver, @Nullable PersonalData message) {}
