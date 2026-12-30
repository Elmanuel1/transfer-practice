package com.example.bankclient

import com.example.bank.generated.FindReturnsResponse
import com.example.bankclient.exception.BankProxyFailedException
import io.grpc.EquivalentAddressGroup
import io.grpc.NameResolver
import io.grpc.NameResolverProvider
import io.grpc.NameResolverRegistry
import io.grpc.StatusOr
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration

import static com.example.transfers.models.bank.Bank.PARTNER

// How a rollout looks to a caller: the name of a proxy gets the address of a new instance, while the old one still runs. Each test
// starts a caller of its own, because the age of its connection counts.
class NewInstanceSpec extends Specification {

    @AutoCleanup
    FakeProxy old = new FakeProxy(Duration.ofSeconds(1))
    @AutoCleanup
    FakeProxy added = new FakeProxy()
    def names = new InstanceResolver()
    TestCaller caller
    def soon = new PollingConditions(timeout: 5, delay: 0.05)

    def setup() {
        NameResolverRegistry.defaultRegistry.register(names)
        [old, added].each { it.answer = FindReturnsResponse.defaultInstance }
        names.ports = [old.port]
        caller = new TestCaller('--bank-client.partner-target=names:///partner-proxy', "--bank-client.north-target=$added.target".toString())
    }

    def cleanup() {
        caller?.close()
        NameResolverRegistry.defaultRegistry.deregister(names)
    }

    def "a new instance gets calls once the connection to the old one is too old, and no call fails"() {
        given:
        def failures = []

        when:
        caller.findReturns(PARTNER)
        names.ports = [old.port, added.port]

        then:
        soon.eventually {
            try {
                caller.findReturns(PARTNER)
            } catch (BankProxyFailedException failed) {
                failures << failed
            }
            assert !added.received.empty
        }
        failures.empty
    }

    def "a call that is open when its connection gets too old still gets its answer"() {
        given: "a connection, and an answer that takes longer than the connection may live"
        caller.findReturns(PARTNER)
        names.ports = [old.port, added.port]
        old.delay = Duration.ofMillis(1500)

        when:
        def returns = caller.findReturns(PARTNER)

        then:
        returns == []
        old.received.size() == 2
        added.received.empty

        when:
        old.delay = Duration.ZERO

        then: "the connection did end, because the caller has asked for the addresses again"
        soon.eventually {
            caller.findReturns(PARTNER)
            assert !added.received.empty
        }
    }

    /** Answers as DNS does: with the addresses of now, and only when somebody asks. */
    static class InstanceResolver extends NameResolverProvider {

        volatile List<Integer> ports

        final String defaultScheme = 'names'

        @Override
        protected boolean isAvailable() { true }

        @Override
        protected int priority() { 5 }

        @Override
        NameResolver newNameResolver(URI target, NameResolver.Args args) {
            target.scheme == defaultScheme ? new Resolver() : null
        }

        class Resolver extends NameResolver {

            private Listener2 listener

            final String serviceAuthority = 'partner-proxy'

            @Override
            void start(Listener2 caller) {
                listener = caller
                refresh()
            }

            @Override
            void refresh() {
                def found = ports.collect { new EquivalentAddressGroup(new InetSocketAddress('127.0.0.1', it)) }
                listener.onResult(ResolutionResult.newBuilder().setAddressesOrError(StatusOr.fromValue(found)).build())
            }

            @Override
            void shutdown() {}
        }
    }
}
