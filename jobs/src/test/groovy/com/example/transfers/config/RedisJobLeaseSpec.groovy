package com.example.transfers.config

import org.springframework.dao.DataAccessException
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import spock.lang.AutoCleanup
import spock.lang.Requires
import spock.lang.Specification

import java.time.Duration

class RedisJobLeaseSpec extends Specification {

    // Nothing listens on port 1.
    @AutoCleanup('destroy')
    def connections = new LettuceConnectionFactory('localhost', 1)

    def "without Redis it says so, and why"() {
        given:
        def lease = new RedisJobLease(connected(connections), 'a-job', Duration.ofMinutes(1))

        when:
        def turn = lease.take()

        then:
        turn instanceof JobLease.Result.Unavailable
        turn.cause() instanceof DataAccessException
    }

    // The next two run in CI, and here when TEST_REDIS_URL has the address of a Redis.
    @Requires({ env.TEST_REDIS_URL })
    def "of two copies one runs the job, and the lease ends before the next run"() {
        given:
        def redis = connected(realRedis())
        def job = UUID.randomUUID().toString()
        def copies = (1..2).collect { new RedisJobLease(redis, job, Duration.ofHours(1)) }

        when: "both ask at the same moment, many times"
        def turns = (1..40).toList().parallelStream().map { copies[it % 2].take() }.toList()

        then:
        turns.count { it instanceof JobLease.Result.Taken } == 1
        turns.count { it instanceof JobLease.Result.HeldByAnotherCopy } == 39
        redis.getExpire("job-lease:$job" as String) in 3200L..3240L

        cleanup:
        redis.delete("job-lease:$job" as String)
    }

    @Requires({ env.TEST_REDIS_URL })
    def "another copy gets the lease once it ends, and another job has its own"() {
        given:
        def redis = connected(realRedis())
        def job = UUID.randomUUID().toString()
        def stopped = new RedisJobLease(redis, job, Duration.ofMillis(500))
        def other = new RedisJobLease(redis, job, Duration.ofMillis(500))

        expect:
        stopped.take() instanceof JobLease.Result.Taken
        other.take() instanceof JobLease.Result.HeldByAnotherCopy
        new RedisJobLease(redis, "$job-2", Duration.ofMillis(500)).take() instanceof JobLease.Result.Taken

        when: "the time between two runs passes"
        sleep(500)

        then:
        other.take() instanceof JobLease.Result.Taken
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
