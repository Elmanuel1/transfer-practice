package com.example.transfers.apis.transfer

import com.example.transfers.config.Metrics
import com.example.transfers.services.transfer.TransferService
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

class OldestTransferAgeSpec extends Specification {

    def registry = new SimpleMeterRegistry()

    def transfers = Stub(TransferService) {
        findOldestDueSince(_) >> Optional.empty()
    }

    def "without such a transfer the age is about 0, and without the database it is no number"() {
        given:
        transfers.findOldestAtBankSince() >>> [Optional.empty()] >> { throw new IllegalStateException('no database') }

        when:
        new OldestTransferAge(transfers, new Metrics(registry))

        then:
        age('due') < 1
        age('at_bank') < 1
        Double.isNaN(age('at_bank'))
    }

    private double age(String state) {
        registry.get('transfers.oldest.age').tag('state', state).timeGauge().value()
    }
}
