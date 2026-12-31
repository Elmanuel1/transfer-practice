package com.example.bankproxy

import com.example.bank.generated.CancelledBy
import com.example.bank.generated.PaymentStatus
import io.grpc.Status

class FindSpec extends ProxySpecification {

    static final Map<String, Object> SENT =
            [sends: 1, first_sent_at: '2026-12-01T10:00:00Z', last_sent_at: '2026-12-01T10:00:00Z']
    static final Map<String, Object> DUE = [next_call_at: '2099-01-01T00:00:00Z']

    def "each payment is answered in the order of the ids, also one that the proxy does not have"() {
        given:
        send(payment())
        def other = id
        id = UUID.randomUUID()
        send(payment())

        expect:
        find(id, 'unknown', other, id).collect { [it.paymentId, it.status] } == [
                [id, PaymentStatus.PAYMENT_STATUS_PENDING],
                ['unknown', PaymentStatus.PAYMENT_STATUS_MISSING],
                [other, PaymentStatus.PAYMENT_STATUS_PENDING],
                [id, PaymentStatus.PAYMENT_STATUS_PENDING]]
        find([] as String[]) == []
    }

    def "a payment that is #row.status gets the status #status"() {
        given:
        insertPayment(row)

        when:
        def found = find(id).first()

        then:
        found.status == status
        found.reasonCode == reason
        found.cancelledBy == by

        where:
        row                                                      | status                                   | reason | by
        [status: 'PENDING', next_call: 'SEND'] + DUE             | PaymentStatus.PAYMENT_STATUS_PENDING     | ''     | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'IN_PROGRESS', next_call: 'FIND_STATUS'] + DUE + SENT | PaymentStatus.PAYMENT_STATUS_IN_PROGRESS | '' | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'PAID'] + SENT                                  | PaymentStatus.PAYMENT_STATUS_PAID        | ''     | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'NOT_PAID'] + SENT                              | PaymentStatus.PAYMENT_STATUS_NOT_PAID    | ''     | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'NOT_PAID', reason_code: 'AC04'] + SENT         | PaymentStatus.PAYMENT_STATUS_NOT_PAID    | 'AC04' | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'FAILED'] + SENT                                | PaymentStatus.PAYMENT_STATUS_NOT_PAID    | ''     | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'FAILED', reason_code: 'AC04'] + SENT           | PaymentStatus.PAYMENT_STATUS_NOT_PAID    | 'AC04' | CancelledBy.CANCELLED_BY_UNSPECIFIED
        [status: 'CANCELLED', cancelled_by: 'CUSTOMER']          | PaymentStatus.PAYMENT_STATUS_CANCELLED   | ''     | CancelledBy.CANCELLED_BY_CUSTOMER
        [status: 'CANCELLED', cancelled_by: 'TIME_LIMIT']        | PaymentStatus.PAYMENT_STATUS_CANCELLED   | ''     | CancelledBy.CANCELLED_BY_TIME_LIMIT
        [status: 'CANCELLED', cancelled_by: 'BANK_UNAVAILABLE']  | PaymentStatus.PAYMENT_STATUS_CANCELLED   | ''     | CancelledBy.CANCELLED_BY_BANK_UNAVAILABLE
        [status: 'CANCELLED', cancelled_by: 'NOT_FOUND'] + SENT  | PaymentStatus.PAYMENT_STATUS_CANCELLED   | ''     | CancelledBy.CANCELLED_BY_NOT_FOUND
    }

    def "at most 100 payments are found at a time"() {
        expect:
        find(*(1..100)*.toString()).size() == 100
        failure { find(*(1..101)*.toString()) }.code == Status.Code.INVALID_ARGUMENT
        failure { find('not an id') }.code == Status.Code.INVALID_ARGUMENT
    }
}
