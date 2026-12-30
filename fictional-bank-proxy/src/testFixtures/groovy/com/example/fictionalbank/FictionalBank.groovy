package com.example.fictionalbank

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import groovy.json.JsonOutput
import groovy.json.JsonSlurper

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * A bank that pays every payment that it gets, also when it gets one twice. A real bank should notice the second one. This one
 * does not, so the tests see each payment that we send too often.
 */
class FictionalBank implements AutoCloseable {

    static final String KEY = System.getenv('BANK_KEY') ?: 'the key of the tests'
    static final String WEBHOOK_KEY = System.getenv('BANK_WEBHOOK_KEY') ?: 'the key for the messages'

    private static final HttpClient HTTP = HttpClient.newHttpClient()

    /** Every request that arrived, in order, with the time. */
    final List<Map> requests = new CopyOnWriteArrayList<>()
    /** What the bank says about each payment that it has. */
    final Map<String, Map> payments = new ConcurrentHashMap<>()
    /** The id of each payment that the bank took. One that it took twice is in here twice. */
    final Queue<String> taken = new ConcurrentLinkedQueue<>()
    /** While it is, every call ends without an answer. */
    volatile boolean isDown

    private final Map<String, Queue<Closure>> sendAnswers = new ConcurrentHashMap<>()
    private final Map<String, Queue<Closure>> cancellationAnswers = new ConcurrentHashMap<>()
    private final Map<String, Queue<Closure>> statusAnswers = new ConcurrentHashMap<>()
    private final HttpServer server

    /**
     * Runs as an app of its own on the first port, and writes the id of each payment that it takes. It rejects a payment with the
     * message "rejected", and sends the money of one with "returned" back to the proxy, which takes messages on the second port.
     */
    static void main(String[] args) {
        def proxy = args[1] as int
        def bank = new FictionalBank(args[0] as int) {
            @Override
            protected Closure decide(Map payment) {
                if (payment.message == 'returned') {
                    Thread.startVirtualThread { sendBack(proxy, payment.paymentId as String) }
                }
                payment.message == 'rejected' ? takes('RJCT', 'AC01') : takes('ACSC')
            }
        }
        while (true) {
            def id = bank.taken.poll()
            id ? println(id) : sleep(100)
        }
    }

    // As a bank does, it repeats the message until the proxy has it.
    private static void sendBack(int proxy, String id) {
        def message = [messageId: "return_$id".toString(), type: 'RETURN', answer: [paymentId: id, status: 'RTND', reasonCode: 'AC04']]
        def saved = false
        while (!saved) {
            sleep(1000)
            try {
                saved = report(proxy, message) == 200
            } catch (IOException ignored) {
                // The proxy is down.
            }
        }
    }

    /** What the bank does with a payment that no test has an answer for. */
    protected Closure decide(Map payment) {
        takes('ACSC')
    }

    FictionalBank(int port = 0) {
        server = HttpServer.create(new InetSocketAddress('127.0.0.1', port), 0)
        server.executor = Executors.newVirtualThreadPerTaskExecutor()
        ['/payments', '/api/payments', '/cancellation-requests'].each { path -> server.createContext(path) { answer(it) } }
        server.start()
    }

    String url() {
        "http://127.0.0.1:$server.address.port"
    }

    /** What the bank does with the next requests to send this payment, one for each. After them, it pays. See the answers below. */
    void onSend(String id, Closure... answers) {
        sendAnswers.computeIfAbsent(id) { new ConcurrentLinkedQueue<>() }.addAll(answers)
    }

    /** What the bank does with the next questions about this payment, one for each. After them, it tells the truth. */
    void onStatus(String id, Closure... answers) {
        statusAnswers.computeIfAbsent(id) { new ConcurrentLinkedQueue<>() }.addAll(answers)
    }

    /** What the bank does with the next requests to cancel this payment, one for each. After them, it cancels what it has not paid. */
    void onCancellation(String id, Closure... answers) {
        cancellationAnswers.computeIfAbsent(id) { new ConcurrentLinkedQueue<>() }.addAll(answers)
    }

    List<Map> cancellations(String id) {
        requests.findAll { it.body.cancellationRequestId && it.paymentId == id }
    }

    List<Map> sends(String id) {
        requests.findAll { it.method == 'POST' && !it.body.cancellationRequestId && it.paymentId == id }
    }

    List<Map> questions(String id) {
        requests.findAll { it.method == 'GET' && it.paymentId == id }
    }

    /** Takes the payment and answers with its status. */
    static Closure takes(String status, String reasonCode = null) {
        return { FictionalBank bank, HttpExchange call, String id ->
            json(call, 200, bank.take(id, status, reasonCode))
        }
    }

    /** Answers with this, and changes nothing. */
    static Closure says(int httpStatus, Object body) {
        return { FictionalBank bank, HttpExchange call, String id ->
            body instanceof Map ? json(call, httpStatus, [paymentId: id] + body) : text(call, httpStatus, body as String)
        }
    }

    static Closure notFound() {
        says(404, [status: 'NOT_FOUND'])
    }

    /** Takes the payment, unless told otherwise, and never answers. */
    static Closure cutsTheConnection(boolean takesIt = true) {
        return { FictionalBank bank, HttpExchange call, String id ->
            if (takesIt) {
                bank.take(id, 'ACSC')
            }
            call.close()
        }
    }

    /** Sends the start of an answer, and then one byte at a time, for ever. */
    static Closure neverFinishesItsAnswer() {
        return { FictionalBank bank, HttpExchange call, String id ->
            bank.take(id, 'ACSC')
            call.sendResponseHeaders(200, 0)
            while (true) {
                call.responseBody.write(32)
                call.responseBody.flush()
                sleep(50)
            }
        }
    }

    /** Does what the other answer does, once the test lets it. */
    static Closure after(CountDownLatch latch, Closure answer) {
        return { FictionalBank bank, HttpExchange call, String id ->
            latch.await()
            answer(bank, call, id)
        }
    }

    @Override
    void close() {
        server.stop(0)
    }

    private Map take(String id, String status, String reasonCode = null) {
        taken << id
        payments[id] = [paymentId: id, status: status, reasonCode: reasonCode]
    }

    private void answer(HttpExchange call) {
        try {
            def body = call.requestBody.getText('UTF-8')
            def sent = call.requestMethod == 'POST'
            def content = sent ? new JsonSlurper().parseText(body) as Map : [:]
            def id = sent ? content.paymentId as String : call.requestURI.path.split('/').last()
            if (call.requestHeaders.getFirst('X-Signature') != signature(call, body)) {
                text(call, 401, 'wrong signature')
                return
            }
            requests << [method: call.requestMethod, paymentId: id, body: content, at: System.nanoTime()]
            if (isDown) {
                return
            }
            def cancels = content.cancellationRequestId
            def next = (cancels ? cancellationAnswers : sent ? sendAnswers : statusAnswers)[id]?.poll()
            (next ?: (cancels ? decides() : sent ? decide(content) : truth()))(this, call, id)
        } catch (IOException ignored) {
            // The proxy has closed the connection.
        } finally {
            call.close()
        }
    }

    private static Closure decides() {
        return { FictionalBank bank, HttpExchange call, String id ->
            def status = bank.payments[id]?.status
            if (status == 'PDNG') {
                bank.payments[id] = [paymentId: id, status: 'RJCT', reasonCode: 'CUST']
            }
            json(call, 200, [paymentId: id] + (status == 'ACSC' ? [status: 'RJCR', reasonCode: 'LEGL'] : status ? [status: 'CNCL'] : [status: 'RJCR', reasonCode: 'NOOR']))
        }
    }

    private static Closure truth() {
        return { FictionalBank bank, HttpExchange call, String id ->
            def payment = bank.payments[id]
            payment ? json(call, 200, payment) : json(call, 404, [paymentId: id, status: 'NOT_FOUND'])
        }
    }

    /** Reports something to a proxy, as a bank does by itself. Returns the HTTP status of the answer. */
    static int report(int port, Map message, Instant time = Instant.now(), String key = WEBHOOK_KEY) {
        post(port, JsonOutput.toJson(message), "$time.epochSecond", key)
    }

    static int post(int port, String body, String time = "${Instant.now().epochSecond}", String key = WEBHOOK_KEY) {
        def request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/bank-messages")).timeout(Duration.ofSeconds(10))
                .header('X-Signature-Time', time).header('X-Signature', hmac(key, "$time\n$body"))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build()
        HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    private static String signature(HttpExchange call, String body) {
        hmac(KEY, [call.requestMethod, call.requestURI.path, body].join('\n'))
    }

    private static String hmac(String key, String text) {
        def mac = Mac.getInstance('HmacSHA256')
        mac.init(new SecretKeySpec(key.getBytes('UTF-8'), 'HmacSHA256'))
        mac.doFinal(text.getBytes('UTF-8')).encodeHex().toString()
    }

    private static void json(HttpExchange call, int status, Map body) {
        text(call, status, JsonOutput.toJson(body))
    }

    private static void text(HttpExchange call, int status, String body) {
        def bytes = body.getBytes('UTF-8')
        call.sendResponseHeaders(status, bytes.length)
        call.responseBody.write(bytes)
    }
}
