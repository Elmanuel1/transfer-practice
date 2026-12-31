package com.example.transfers.apis.transfer

import com.example.transfers.config.Metrics
import com.example.transfers.services.transfer.TransferService
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

class OldestTransferAgeSpec extends Specification {

    def registry = new SimpleMeterRegistry()

    def "without such a transfer the age is about 0, and without the database it is no number"() {
        given:
        def transferService = Stub(TransferService) {
            findOldestDueSince(_) >>> [Optional.empty()] >> { throw new IllegalStateException('no database') }
        }

        when:
        new OldestTransferAge(transferService, new Metrics(registry))

        then:
        age() < 1
        Double.isNaN(age())
    }

    private double age() {
        registry.get('transfers.oldest.age').tag('state', 'due').timeGauge().value()
    }
}
