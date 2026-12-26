package com.example.ledgerclient.config;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.LedgerReaderGrpc;
import com.example.ledgerclient.clients.GrpcLedgerClient;
import com.example.ledgerclient.clients.LedgerClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ChannelBuilderOptions;
import org.springframework.grpc.client.GrpcChannelFactory;

/** An app that calls the ledger imports this, and ledger-client.properties with the settings of both channels. */
@Configuration
public class LedgerClientConfig {

    @Bean
    LedgerClient ledgerClient(GrpcChannelFactory channels) {
        // The caller decides when to try again, so gRPC does not.
        ChannelBuilderOptions once = ChannelBuilderOptions.defaults().withCustomizer((name, channel) -> channel.disableRetry());
        return new GrpcLedgerClient(
                LedgerGrpc.newBlockingStub(channels.createChannel("ledger-writer", once)),
                LedgerReaderGrpc.newBlockingStub(channels.createChannel("ledger-reader", once)));
    }
}
