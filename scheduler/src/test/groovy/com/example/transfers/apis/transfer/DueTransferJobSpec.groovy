package com.example.transfers.apis.transfer

import com.example.transfers.services.transfer.TransferService
import spock.lang.Specification

import java.time.Instant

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

    def "each transfer is sent with the time of its own turn, so a rate that got too old meanwhile is noticed"() {
        given:
        def transfers = Mock(TransferService)
        Instant firstEnded = null

        when:
        new DueTransferJob(transfers).sendDue()

        then:
        1 * transfers.findDue(_) >> ['slow', 'next']
        1 * transfers.sendScheduled('slow', _) >> { sleep(20); firstEnded = Instant.now() }
        1 * transfers.sendScheduled('next', _) >> { String id, Instant now -> assert !now.isBefore(firstEnded) }
    }
}
