package com.example.bankproxy

import com.example.bank.generated.*
import com.example.testbank.TestBankApplication
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification

// Calls the running app over the network, as the transfer apps do.
// Nothing here takes the metrics, and an export that fails would write an error to the log.
@SpringBootTest(classes = TestBankApplication, properties = 'management.otlp.metrics.export.enabled=false')
abstract class ProxySpecification extends Specification {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        settings.add('spring.datasource.url') { BankDatabase.url() }
    }

    @LocalGrpcServerPort
    int port

    // A superuser, and not the user of the app.
    JdbcClient jdbc = JdbcClient.create(BankDatabase.dataSource())
    ManagedChannel channel
    BankPaymentsGrpc.BankPaymentsBlockingStub proxy
    String id = UUID.randomUUID()

    def setup() {
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', port).usePlaintext().build()
        proxy = BankPaymentsGrpc.newBlockingStub(channel)
    }

    def cleanup() {
        channel.shutdownNow()
    }

    SendRequest.Builder payment(String amount = '10.50', String currency = 'USD') {
        SendRequest.newBuilder().setPaymentId(id)
                .setAmount(Money.newBuilder().setValue(amount).setCurrency(currency))
                .setSender(Sender.newBuilder().setAccountId('acc_1').setName('Alice Sender').setStreet('1 Main Street')
                        .setPostcode('100001').setTown('Lagos').setCountry('NG'))
                .setReceiver(Receiver.newBuilder().setName('Bob Receiver').setBank('ABCDUS33').setAccountNumber('0123456789'))
                .setMessage('Rent of May')
    }

    Payment send(SendRequest.Builder payment) {
        proxy.send(payment.build()).payment
    }

    List<Payment> find(String... ids) {
        proxy.find(FindRequest.newBuilder().addAllPaymentIds(ids as List).build()).paymentsList
    }

    /** A payment that the bank has had, straight into the table. */
    void insertPayment(Map<String, Object> state) {
        def values = [id: id, amount: 5, currency: 'USD', sender_account_id: 'acc_1', sender_name: 'Alice', sender_street: 'Street',
                      sender_postcode: '1', sender_town: 'Lagos', sender_country: 'NG', receiver_name: 'Bob', receiver_bank: 'ABCDUS33',
                      receiver_account_number: '1', status: 'PENDING'] + state
        def columns = values.keySet().join(', ')
        def times = values.keySet().collect { it.endsWith('_at') ? "CAST(:$it AS TIMESTAMP WITH TIME ZONE)" : ":$it" }.join(', ')
        jdbc.sql("INSERT INTO payments ($columns) VALUES ($times)".toString()).params(values).update()
    }

    static Status failure(Closure call) {
        try {
            call()
            Status.OK
        } catch (StatusRuntimeException failed) {
            failed.status
        }
    }
}
