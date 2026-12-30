package com.example.bankproxy

import com.example.bank.generated.BankPaymentsGrpc
import io.grpc.Channel
import io.grpc.Metadata
import io.grpc.stub.MetadataUtils

/** Calls a proxy as the transfer apps do, with the name of the bank in each call. */
class TestCaller {

    static BankPaymentsGrpc.BankPaymentsBlockingStub of(Channel channel, String bank = 'PARTNER') {
        def headers = new Metadata()
        if (bank != null) {
            headers.put(Metadata.Key.of('bank', Metadata.ASCII_STRING_MARSHALLER), bank)
        }
        BankPaymentsGrpc.newBlockingStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
    }
}
