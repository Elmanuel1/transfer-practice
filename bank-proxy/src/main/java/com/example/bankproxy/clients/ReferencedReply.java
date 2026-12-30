package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.BankReply;
import com.example.bankproxy.models.payment.OriginalTransactionReference;

/** A reply, with the payment that the bank says it is about. A response that cannot be read has no answer and no reference. */
public record ReferencedReply<R extends BankReply>(OriginalTransactionReference reference, R reply) {}
