package com.example.transfers.apis.transfer

import com.example.transfers.services.transfer.TransferService
import spock.lang.Specification

class DueTransferJobSpec extends Specification {

    def "a transfer that fails does not stop the next one"() {
        given:
        def transfers = Mock(TransferService)

        when:
        new DueTransferJob(transfers).sendDue()

        then:
        1 * transfers.findDue(_) >> ['first', 'second']
        1 * transfers.sendScheduled('first', _) >> { throw new IllegalStateException('no database') }
        1 * transfers.sendScheduled('second', _)
    }
}
