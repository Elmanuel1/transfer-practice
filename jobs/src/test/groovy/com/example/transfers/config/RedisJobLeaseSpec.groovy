package com.example.transfers.config

import com.example.transfers.config.JobLease.WithoutRedis
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import spock.lang.AutoCleanup
import spock.lang.Requires
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class RedisJobLeaseSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def job = UUID.randomUUID().toString()
    def runs = new AtomicInteger()

    // Nothing listens on port 1.
    @AutoCleanup('destroy')
    def connections = new LettuceConnectionFactory('localhost', 1)

    def "without Redis a job that has to #choice runs #times times, and each turn is counted"() {
        given:
        def lease = copy(connected(connections), job, Duration.ofMinutes(1), choice)

        when:
        2.times { lease.run { runs.incrementAndGet() } }

        then:
        runs.get() == times
        turns('redis-down') == 2
        turns('taken') == 0
        turns('held-by-another-copy') == 0

        where:
        choice            | times
        WithoutRedis.RUN  | 2
        WithoutRedis.SKIP | 0
    }

    // The next three run in CI, and here when TEST_REDIS_URL has the address of a Redis.
    @Requires({ env.TEST_REDIS_URL })
    def "of two copies one runs the job, and the lease ends before the next run"() {
        given:
        def redis = connected(realRedis())
        def copies = (1..2).collect { copy(redis, job, Duration.ofHours(1)) }

        when: "both ask at the same moment, many times"
        (1..40).toList().parallelStream().forEach { copies[it % 2].run { runs.incrementAndGet() } }

        then:
        runs.get() == 1
        turns('taken') == 1
        turns('held-by-another-copy') == 39
        redis.getExpire("job-lease:$job" as String) in 3200L..3240L

        cleanup:
        redis.delete("job-lease:$job" as String)
    }

    @Requires({ env.TEST_REDIS_URL })
    def "another copy runs the job once the lease ends, and another job has its own lease"() {
        given:
        def redis = connected(realRedis())
        def every = Duration.ofMillis(500)
        def stopped = copy(redis, job, every)
        def other = copy(redis, job, every)

        when:
        [stopped, other, copy(redis, "$job-2", every)].each { it.run { runs.incrementAndGet() } }

        then:
        runs.get() == 2

        when: "the time between two runs passes"
        sleep(500)
        other.run { runs.incrementAndGet() }

        then:
        runs.get() == 3
    }

    @Requires({ env.TEST_REDIS_URL })
    def "a job that fails keeps its lease, and its error is not hidden"() {
        given:
        def lease = copy(connected(realRedis()), job, Duration.ofSeconds(2))

        when:
        lease.run { throw new IllegalStateException('the job failed') }

        then:
        thrown(IllegalStateException)

        when:
        lease.run { runs.incrementAndGet() }

        then:
        runs.get() == 0
    }

    private RedisJobLease copy(StringRedisTemplate redis, String job, Duration every, WithoutRedis choice = WithoutRedis.SKIP) {
        new RedisJobLease(redis, new Metrics(registry), job, every, choice)
    }

    private double turns(String result) {
        registry.get('job.turns').tags('job', job, 'result', result).counter().count()
    }

    private LettuceConnectionFactory realRedis() {
        def address = URI.create(System.getenv('TEST_REDIS_URL'))
        connections = new LettuceConnectionFactory(address.host, address.port)
    }

    private static StringRedisTemplate connected(LettuceConnectionFactory connections) {
        connections.afterPropertiesSet()
        connections.start()
        new StringRedisTemplate(connections)
    }
}
