package com.example.transfers.database

import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionSystemException
import org.springframework.transaction.support.SimpleTransactionStatus
import spock.lang.Specification

import java.util.function.Consumer

class DatabaseSpec extends Specification {

    def steps = []
    def transactions = Stub(PlatformTransactionManager) {
        getTransaction(_) >> new SimpleTransactionStatus()
        commit(_) >> { steps << 'commit' }
        rollback(_) >> { steps << 'rollback' }
    }

    def "what waits for the commit runs after it, in order"() {
        when:
        new Database(transactions).inTransaction({ tx ->
            ['first', 'second'].each { step -> tx.afterCommit { steps << step } }
            steps << 'work'
        } as Consumer<DbTransaction>)

        then:
        steps == ['work', 'commit', 'first', 'second']
    }

    def "when the work fails, nothing that waits for the commit runs"() {
        when:
        new Database(transactions).inTransaction({ tx ->
            tx.afterCommit { steps << 'too early' }
            throw new IllegalStateException()
        } as Consumer<DbTransaction>)

        then:
        thrown(IllegalStateException)
        steps == ['rollback']
    }

    def "a commit that ends with an error can be saved, so what waits for it runs"() {
        given:
        def manager = Stub(PlatformTransactionManager) {
            getTransaction(_) >> new SimpleTransactionStatus()
            commit(_) >> { throw new TransactionSystemException('no answer') }
        }

        when:
        new Database(manager).inTransaction({ tx -> tx.afterCommit { steps << 'told' } } as Consumer<DbTransaction>)

        then:
        thrown(TransactionSystemException)
        steps == ['told']
    }
}
