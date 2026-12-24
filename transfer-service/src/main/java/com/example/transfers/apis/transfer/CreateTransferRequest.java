package com.example.transfers.apis.transfer;

import com.example.transfers.config.StorableText;
import jakarta.validation.constraints.NotBlank;

record CreateTransferRequest(@NotBlank @StorableText String quoteId) {}
