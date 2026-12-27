package com.example.bankproxy

import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource

import java.sql.Timestamp

// What the tables refuse, whatever the code above them does.
class PaymentTableSpec extends ProxySpecification {

    static final Map<String, Object> SENT = FindSpec.SENT
    static final Map<String, Object> DUE = [next_call: 'FIND_STATUS'] + FindSpec.DUE
    static final Map<String, Object> WITHOUT_PEOPLE = ['sender_account_id', 'sender_name', 'sender_street', 'sender_postcode', 'sender_town',
            'sender_country', 'receiver_name', 'receiver_bank', 'receiver_account_number'].collectEntries { [it, null] }

    def "a payment cannot be #what"() {
        when:
        insertPayment(row)

        then:
        def refused = thrown(DataIntegrityViolationException)
        refused.message.contains(rule)

        where:
        what                                 | rule                                      | row
        'in an unknown status'               | 'known_status'                            | [status: 'LOST']
        'without an amount'                  | 'payments_amount_check'                   | DUE + [amount: 0]
        'pending without a next call'        | 'next_call_fits_the_status'               | [status: 'PENDING']
        'in progress without a next call'    | 'next_call_fits_the_status'               | [status: 'IN_PROGRESS'] + SENT
        'in progress without a time'         | 'next_call_fits_the_status'               | [status: 'IN_PROGRESS', next_call: 'FIND_STATUS'] + SENT
        'final with a next call'             | 'next_call_fits_the_status'               | [status: 'PAID'] + SENT + DUE
        'waiting for an unknown call'        | 'known_next_call'                         | DUE + [next_call: 'DANCE']
        'pending after a send'               | 'sends_fit_the_status'                    | [status: 'PENDING'] + SENT + DUE
        'in progress without a send'         | 'sends_fit_the_status'                    | [status: 'IN_PROGRESS'] + DUE
        'paid without a send'                | 'sends_fit_the_status'                    | [status: 'PAID']
        'sent without a time'                | 'sends_have_a_time'                       | [status: 'PAID', sends: 1]
        'sent four times'                    | 'payments_sends_check'                    | [status: 'PAID'] + SENT + [sends: 4]
        'paid for a reason'                  | 'only_a_failure_has_a_reason'             | [status: 'PAID', reason_code: 'AC04'] + SENT
        'cancelled by nobody'                | 'only_a_cancelled_payment_has_a_canceller' | [status: 'CANCELLED']
        'paid and cancelled'                 | 'only_a_cancelled_payment_has_a_canceller' | [status: 'PAID', cancelled_by: 'CUSTOMER'] + SENT
        'cancelled by a stranger'            | 'known_canceller'                         | [status: 'CANCELLED', cancelled_by: 'EVE']
        'sent next without its people'       | 'only_a_whole_payment_is_sent_next'       | DUE + WITHOUT_PEOPLE + [next_call: 'SEND']
        'without a receiver but with sender' | 'all_people_or_none'                      | DUE + [receiver_name: null]
    }

    def "a cancellation request cannot be #what"() {
        given:
        insertPayment([status: 'CANCELLED', cancelled_by: 'CUSTOMER'])

        when:
        def values = [payment_id: id, requested_by: 'CUSTOMER', status: 'PENDING', reason_code: 'CUST'] + row
        jdbc.sql("INSERT INTO cancellation_requests (${values.keySet().join(', ')}) VALUES (${values.keySet().collect { ":$it" }.join(', ')})".toString())
                .params(values).update()

        then:
        def refused = thrown(DataIntegrityViolationException)
        refused.message.contains(rule)

        where:
        what                            | rule                          | row
        'asked for by a stranger'       | 'known_requester'             | [requested_by: 'EVE']
        'in an unknown status'          | 'known_cancellation_status'   | [status: 'MAYBE']
        'sent without an id'            | 'messages_have_an_id'         | [messages: 1]
        'sent three times'              | 'messages_check'              | [messages: 3]
        'answered before it was sent'   | 'only_a_message_has_an_answer' | [answer: 'CNCL']
        'answered in an unknown way'    | 'known_answer'                | [messages: 1, message_id: 'm', sent_at: new Timestamp(0), answer: 'WHAT']
        'given a reason without answer' | 'only_an_answer_has_a_reason' | [answer_reason_code: 'NOOR']
        'decided without a time'        | 'only_a_decision_has_a_time'  | [status: 'ACCEPTED']
    }

    def "a message of a bank is saved once, and an answer to a call has no message id"() {
        given:
        def save = { messageId ->
            jdbc.sql('INSERT INTO bank_messages (message_id, payment_id, code) VALUES (?, ?, ?)').params([messageId, id, 'ACSC']).update()
        }
        2.times { save(null) }
        save(id)

        when:
        save(id)

        then:
        thrown(DataIntegrityViolationException)
    }

    def "the user of the app cannot #statement"() {
        when:
        JdbcClient.create(new DriverManagerDataSource(BankDatabase.url())).sql(statement).update()

        then:
        def refused = thrown(DataAccessException)
        refused.rootCause.SQLState == '42501'

        where:
        statement << ['DELETE FROM payments', "UPDATE payments SET amount = 1", "UPDATE payments SET receiver_account_number = '1'", 'TRUNCATE payments', 'DROP TABLE payments',
                      'CREATE TABLE copies (id INT)', 'TABLE bank_messages', 'DELETE FROM bank_messages', 'DELETE FROM returns', 'UPDATE returns SET amount = 1', 'TABLE flyway_schema_history']
    }
}
