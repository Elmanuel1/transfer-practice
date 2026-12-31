package com.example.transfers.apis.transfer

import com.example.transfers.services.transfer.TransferService
import spock.lang.Specification

import java.time.Instant

class DueTransferJobSpec extends Specification {

    def "a transfer that fails does not stop the next one"() {
        given:
        def transferService = Mock(TransferService)

        when:
        new DueTransferJob(transferService).sendDue()

        then:
        1 * transferService.findDue(_) >> ['first', 'second']
        1 * transferService.sendScheduled('first', _) >> { throw new IllegalStateException('no database') }
        1 * transferService.sendScheduled('second', _)
    }

    def "each transfer is sent with the time of its own turn, so a rate that got too old meanwhile is noticed"() {
        given:
        def transferService = Mock(TransferService)
        Instant firstEnded = null

        when:
        new DueTransferJob(transferService).sendDue()

        then:
        1 * transferService.findDue(_) >> ['slow', 'next']
        1 * transferService.sendScheduled('slow', _) >> { sleep(20); firstEnded = Instant.now() }
        1 * transferService.sendScheduled('next', _) >> { String id, Instant now -> assert !now.isBefore(firstEnded) }
    }
}
