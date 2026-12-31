package com.example.bankproxy.apis.message

import com.example.bankproxy.config.BankProxyProperties
import com.example.bankproxy.exception.MessageFailedException
import com.example.bankproxy.services.message.MessageService
import spock.lang.Specification

import java.time.Duration

class MessageWorkerSpec extends Specification {

    def messageService = Mock(MessageService)
    def properties = new BankProxyProperties('PARTNER', null, null, null, null, Duration.ofSeconds(1), null, 1, 50, 3, null, null, [], true, null, null, null, null, null, null)
    def worker = new MessageWorker(messageService, properties)

    def "one look sets every message aside that fails, and still processes the later ones"() {
        given: "three messages that fail, one after the other"
        def failing = ['1', '2', '3']

        when:
        worker.processMessages()

        then:
        3 * messageService.processNext(50) >> { throw failure(failing.first()) }
        3 * messageService.setAside(_ as String) >> { String messageId -> failing.remove(messageId) }

        then: "the fourth batch has only later messages"
        1 * messageService.processNext(50) >> 7
        failing.empty
    }

    def "a message that cannot be set aside ends the look, so it is not tried again at once"() {
        when:
        worker.processMessages()

        then:
        1 * messageService.processNext(50) >> { throw failure('1') }
        1 * messageService.setAside('1') >> { throw new IllegalStateException('the database is down') }
        noExceptionThrown()
    }

    private static MessageFailedException failure(String messageId) {
        new MessageFailedException(messageId, new IllegalStateException('it is locked'))
    }
}
