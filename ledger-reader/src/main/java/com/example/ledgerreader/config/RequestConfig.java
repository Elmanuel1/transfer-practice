package com.example.ledgerreader.config;

import com.example.ledger.generated.LedgerProto;
import com.example.transfers.apis.request.RequestInterceptor;
import com.example.transfers.apis.request.RequestValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.GlobalServerInterceptor;

@Configuration
class RequestConfig {

    @Bean
    @GlobalServerInterceptor
    RequestInterceptor requestInterceptor() {
        return new RequestInterceptor(new RequestValidator(LedgerProto.getDescriptor()));
    }
}
