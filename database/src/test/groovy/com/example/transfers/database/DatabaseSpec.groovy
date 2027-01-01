package com.example.transfers.database

import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import spock.lang.Specification

import java.time.Duration

class DatabaseSpec extends Specification {

    def "the age of a saved value counts from before its transaction"() {
        given:
        def database = new Database(Stub(PlatformTransactionManager) {
            getTransaction(_) >> new SimpleTransactionStatus()
        })

        when:
        def saved = database.commitAll { sleep(50); ['payment'] }.first()

        then:
        saved.value() == 'payment'
        saved.age() >= Duration.ofMillis(50)
    }
}
