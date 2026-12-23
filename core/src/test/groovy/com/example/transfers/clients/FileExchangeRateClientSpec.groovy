package com.example.transfers.clients

import com.example.transfers.config.ExchangeRateProperties
import com.example.transfers.exception.ExchangeRatesUnavailableException
import com.example.transfers.exception.MissingExchangeRateException
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

import static com.example.transfers.models.currency.Currency.*

class FileExchangeRateClientSpec extends Specification {

    @TempDir
    Path folder

    def "a changed file counts on the next call"() {
        given:
        def client = clientFor('USD.EUR=0.92')

        expect:
        client.findExchangeRate(USD, EUR) == 0.92

        when:
        Files.writeString(folder.resolve('rates'), 'USD.EUR=0.95')

        then:
        client.findExchangeRate(USD, EUR) == 0.95
    }

    def "a pair that is not in the file is refused"() {
        when:
        clientFor('USD.EUR=0.92').findExchangeRate(EUR, USD)

        then:
        thrown(MissingExchangeRateException)
    }

    def "a rate of '#rate' is never used"() {
        when:
        clientFor("USD.EUR=$rate").findExchangeRate(USD, EUR)

        then:
        thrown(ExchangeRatesUnavailableException)

        where:
        rate << ['', 'abc', '0', '-1', '\\uZZZZ', '0.9200000000000000001', '1000000', '1E+30']
    }

    def "a rate keeps up to 18 decimals, and zeros after them do not count"() {
        expect:
        clientFor("USD.EUR=$rate").findExchangeRate(USD, EUR) == new BigDecimal(rate)

        where:
        rate << ['0.920000000000000001', '0.92000000000000000000', '999999.99']
    }

    def "a missing file means the rates are unavailable"() {
        when:
        new FileExchangeRateClient(new ExchangeRateProperties(folder.resolve('none'))).findExchangeRate(USD, EUR)

        then:
        thrown(ExchangeRatesUnavailableException)
    }

    private FileExchangeRateClient clientFor(String content) {
        def file = Files.writeString(folder.resolve('rates'), content)
        new FileExchangeRateClient(new ExchangeRateProperties(file))
    }
}
