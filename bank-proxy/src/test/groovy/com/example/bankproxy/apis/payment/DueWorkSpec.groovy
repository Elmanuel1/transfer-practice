package com.example.bankproxy.apis.payment

import spock.lang.Specification

import java.util.function.Consumer
import java.util.function.Supplier

class DueWorkSpec extends Specification {

    def "a thread that was about to look for work takes none once the app stops"() {
        given:
        Supplier<Optional<String>> take = Mock()
        def work = new DueWork<String>('sends', 1, take, Stub(Consumer))

        when:
        work.takeNoMore()
        work.run()

        then:
        0 * take.get()
    }
}
