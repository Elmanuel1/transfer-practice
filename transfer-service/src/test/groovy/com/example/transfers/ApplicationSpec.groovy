package com.example.transfers

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import spock.lang.Specification

@SpringBootTest(properties = ['ledger.client.writer-target=static://127.0.0.1:1', 'ledger.client.reader-target=static://127.0.0.1:1'])
class ApplicationSpec extends Specification {

    @Autowired
    ApplicationContext context

    def "starts the application context"() {
        expect:
        context.getBean(TransferServiceApplication)
    }
}
