package com.example.fictionalbank

/**
 * The fictional bank as an app of its own, for the fault test. It writes TAKEN and PAID with the id of each payment that it takes and
 * pays. The message of a payment says what it does: "rejected" is refused, the money of "returned" comes back, and others are paid later.
 */
class FictionalBankApp extends FictionalBank {

    // A customer who cancels in this time is in time.
    private static final int PAYS_AFTER_MILLIS = 2000

    private final int proxy

    /** The bank listens on the first port, and sends its messages to the second one. */
    static void main(String[] args) {
        new FictionalBankApp(args[0] as int, args[1] as int)
        Thread.currentThread().join()
    }

    FictionalBankApp(int port, int proxy) {
        super(port)
        this.proxy = proxy
    }

    @Override
    protected Closure decide(Map payment) {
        def id = payment.paymentId as String
        switch (payment.message) {
            case 'rejected':
                return takes('RJCT', 'AC01')
            case 'returned':
                Thread.startVirtualThread { sendBack(id) }
                return takes('ACSC')
            default:
                return takes('PDNG')
        }
    }

    @Override
    protected Map take(String id, String status, String reasonCode) {
        println("TAKEN $id")
        if (status == 'ACSC') {
            println("PAID $id")
        }
        def answer = super.take(id, status, reasonCode)
        if (status == 'PDNG') {
            Thread.startVirtualThread { pay(id) }
        }
        answer
    }

    // It tells the proxy once. When that gets lost, the proxy has to ask.
    private void pay(String id) {
        sleep(PAYS_AFTER_MILLIS)
        def paid = [paymentId: id, status: 'ACSC', reasonCode: null]
        if (payments.replace(id, [paymentId: id, status: 'PDNG', reasonCode: null], paid)) {
            println("PAID $id")
            tell([messageId: "paid_$id".toString(), type: 'STATUS', answer: paid])
        }
    }

    // As a bank does, it repeats this until the proxy has it.
    private void sendBack(String id) {
        def message = [messageId: "return_$id".toString(), type: 'RETURN', answer: [paymentId: id, status: 'RTND', reasonCode: 'AC04']]
        sleep(1000)
        while (!tell(message)) {
            sleep(1000)
        }
    }

    private boolean tell(Map message) {
        try {
            return report(proxy, message) == 200
        } catch (IOException ignored) {
            return false
        }
    }
}
