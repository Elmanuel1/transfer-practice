package com.example.fictionalbankproxy

import com.example.bank.generated.BankPaymentsGrpc
import com.example.bank.generated.SendRequest
import io.grpc.ManagedChannelBuilder

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** An instance in a process of its own, so a test can kill it. */
class ProxyProcess {

    private final Process process
    private final CompletableFuture<Integer> port = new CompletableFuture<>()

    ProxyProcess(String bankUrl, Map<String, Object> settings = [:]) {
        def java = "${System.getProperty('java.home')}/bin/java".toString()
        process = new ProcessBuilder([java, '-Xmx256m', '-cp', System.getProperty('java.class.path'),
                                      FictionalBankProxyApplication.name, *ProxyApp.arguments(bankUrl, settings)])
                .redirectErrorStream(true).start()
        Runtime.runtime.addShutdownHook(new Thread({ kill() }))
        Thread.startVirtualThread {
            process.inputStream.eachLine {
                println("[instance] $it")
                def started = it =~ /gRPC Server started.*port: (\d+)/
                started ? port.complete(started[0][1] as int) : null
            }
            port.completeExceptionally(new IllegalStateException('The instance stopped'))
        }
    }

    void send(SendRequest payment) {
        def channel = ManagedChannelBuilder.forAddress('127.0.0.1', port.get(60, TimeUnit.SECONDS)).usePlaintext().build()
        BankPaymentsGrpc.newBlockingStub(channel).send(payment)
        channel.shutdownNow()
    }

    void kill() {
        process.destroyForcibly().waitFor()
    }
}
