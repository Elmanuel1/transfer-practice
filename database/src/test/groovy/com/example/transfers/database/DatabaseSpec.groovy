package com.example.transfers.database

import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import spock.lang.Specification

import java.time.Duration

class DatabaseSpec extends Specification {

    def "the age of a saved value counts from before its transaction, for a value #what"() {
        given:
        def database = new Database(Stub(PlatformTransactionManager) {
            getTransaction(_) >> new SimpleTransactionStatus()
        })

        when:
        def saved = save(database)

        then:
        saved.value() == 'payment'
        saved.age() >= Duration.ofMillis(50)

        where:
        what                    | save
        'in a list'             | { Database it -> it.commitAll { sleep(50); ['payment'] }.first() }
        'that can be left out'  | { Database it -> it.commitEach { sleep(50); [Optional.of('payment')] }.first().get() }
    }
}
