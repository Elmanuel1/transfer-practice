package com.example.transfers

import com.example.transfers.services.exchangerate.ExchangeRateService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

// The permissions that README.md lists for this app are enough, and allow nothing else.
@DirtiesContext
@SpringBootTest(properties = 'exchange-rates.fetch-every=100ms')
class PermissionsSpec extends Specification {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        PostgresDatabase.useAs('exchange_rates', settings, ['SELECT, INSERT ON exchange_rates'])
    }

    @Autowired
    ExchangeRateService exchangeRateService

    @Autowired
    JdbcClient jdbc

    def "it saves the rates"() {
        expect:
        new PollingConditions(timeout: 20).eventually { assert exchangeRateService.find(USD, EUR, Instant.now()) > 0 }
    }

    def "it cannot #statement"() {
        when:
        jdbc.sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['CREATE TABLE copies (id INT)', 'DROP TABLE exchange_rates', 'DELETE FROM exchange_rates',
                      'UPDATE exchange_rates SET rate = 1', 'TABLE users', 'TABLE transfers']
    }
}
