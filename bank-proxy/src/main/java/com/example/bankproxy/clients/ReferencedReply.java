package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.BankReply;
import com.example.bankproxy.models.payment.OriginalTransactionReference;

/** Joins a reply with the payment that the bank says it is about. */
public record ReferencedReply<R extends BankReply>(OriginalTransactionReference reference, R reply) {}
