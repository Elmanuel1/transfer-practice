package com.example.transfers

import com.example.ledgerclient.clients.LedgerClient
import com.example.transfers.services.account.AccountService
import com.example.transfers.services.exchangerate.ExchangeRateService
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import com.sun.net.httpserver.HttpServer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

import static com.example.transfers.models.currency.Currency.*

// Its job must not go on while other tests run.
@DirtiesContext
@SpringBootTest(properties = [
        'exchange-rates.fetch-every=100ms',
        // Nothing listens there: it has to work without Redis.
        'spring.data.redis.url=redis://localhost:1',
        'management.otlp.metrics.export.enabled=true',
        'management.otlp.metrics.export.step=1s'])
class ExchangeRatesApplicationSpec extends Specification {

    static final File RATES = File.createTempFile('rates', '.properties')
    static final HttpServer COLLECTOR = HttpServer.create(new InetSocketAddress('localhost', 0), 0)
    static final List<String> RECEIVED = new CopyOnWriteArrayList<>()

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        RATES.text = 'USD.EUR=0.92'
        COLLECTOR.createContext('/v1/metrics') { exchange ->
            // Names stay readable in the binary format.
            RECEIVED << new String(exchange.requestBody.readAllBytes(), StandardCharsets.ISO_8859_1)
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        COLLECTOR.start()
        registry.add('exchange-rates.file') { RATES.toString() }
        registry.add('management.otlp.metrics.export.url') { "http://localhost:${COLLECTOR.address.port}/v1/metrics" }
    }

    def cleanupSpec() {
        COLLECTOR.stop(0)
        RATES.delete()
    }

    @Autowired
    ExchangeRateService exchangeRateService

    @Autowired
    ApplicationContext context

    def "the running app saves the rates, and the newest one counts, also without Redis"() {
        expect:
        eventually { exchangeRateService.find(USD, EUR, Instant.now()) == 0.92 }

        when:
        RATES.text = 'USD.EUR=0.95'

        then:
        eventually { exchangeRateService.find(USD, EUR, Instant.now()) == 0.95 }
    }

    def "it starts no service for transfers, quotes or accounts, and no client of the ledger"() {
        expect:
        [TransferService, QuoteService, AccountService, LedgerClient].every { context.getBeanNamesForType(it).length == 0 }
    }

    def "it sends the metrics that the alarms need"() {
        expect:
        eventually {
            RECEIVED.any { it.contains('exchange.rates.age') && it.contains('exchange.rates.invalidation.failures')
                    && it.contains('job.failures')
                    && it.contains('job.turns') }
        }
    }

    private static void eventually(Closure<Boolean> check) {
        new PollingConditions(timeout: 20).eventually { assert check() }
    }
}
