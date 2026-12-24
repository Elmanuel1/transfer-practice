package com.example.transfers.clients

import com.example.transfers.config.RateSourceProperties
import com.example.transfers.exception.ExchangeRatesUnavailableException
import com.example.transfers.models.exchangerate.ExchangeRate
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class FileExchangeRateProviderSpec extends Specification {

    @TempDir
    Path folder

    Instant now = Instant.now()

    def "a line of '#line' is left out, and the others count"() {
        expect:
        fetch("USD.EUR=0.92\n$line") == [new ExchangeRate(USD, EUR, 0.92, now, now)]

        where:
        line << ['EUR.USD=', 'EUR.USD=abc', 'EUR.USD=0', 'EUR.USD=-1', 'EUR.USD=1000000', 'EUR.XXX=1', 'EURUSD=1']
    }

    def "a file that cannot be read means there are no rates"() {
        when:
        fetch('USD.EUR=\\uZZZZ')

        then:
        thrown(ExchangeRatesUnavailableException)

        when:
        new FileExchangeRateProvider(new RateSourceProperties(folder.resolve('none'), Duration.ofMinutes(1))).fetchAll(now)

        then:
        thrown(ExchangeRatesUnavailableException)
    }

    private List<ExchangeRate> fetch(String content) {
        def file = Files.writeString(folder.resolve('rates'), content)
        new FileExchangeRateProvider(new RateSourceProperties(file, Duration.ofMinutes(1))).fetchAll(now)
    }
}
