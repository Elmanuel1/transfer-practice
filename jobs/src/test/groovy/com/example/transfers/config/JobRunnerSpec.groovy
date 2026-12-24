package com.example.transfers.config

import com.example.transfers.config.Job.WithoutRedis
import com.example.transfers.exception.DuplicateJobNameException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import spock.lang.AutoCleanup
import spock.lang.Requires
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class JobRunnerSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def name = UUID.randomUUID().toString()
    def runs = new AtomicInteger()

    // Nothing listens on port 1.
    @AutoCleanup('destroy')
    def connections = new LettuceConnectionFactory('localhost', 1)

    def "without Redis a job that has to #choice runs #times times, and each turn is counted"() {
        given:
        def runner = copy(connected(connections), name, Duration.ofMinutes(1), choice)

        when:
        2.times { runner.run() }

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

    // The next two run in CI, and here when TEST_REDIS_URL has the address of a Redis.
    @Requires({ env.TEST_REDIS_URL })
    def "of two copies one runs the job, and the lease ends before the next run"() {
        given:
        def redis = connected(realRedis())
        def copies = (1..2).collect { copy(redis, name, Duration.ofHours(1)) }

        when: "both ask at the same moment, many times"
        (1..40).toList().parallelStream().forEach { copies[it % 2].run() }

        then:
        runs.get() == 1
        turns('taken') == 1
        turns('held-by-another-copy') == 39
        redis.getExpire("job-lease:$name" as String) in 3200L..3240L

        cleanup:
        redis.delete("job-lease:$name" as String)
    }

    @Requires({ env.TEST_REDIS_URL })
    def "another copy runs the job once the lease ends, and another job has its own lease"() {
        given:
        def redis = connected(realRedis())
        def every = Duration.ofMillis(500)
        def stopped = copy(redis, name, every)
        def other = copy(redis, name, every)

        when:
        [stopped, other, copy(redis, "$name-2", every)].each { it.run() }

        then:
        runs.get() == 2

        when: "the time between two runs passes"
        sleep(500)
        other.run()

        then:
        runs.get() == 3
    }

    def "a job that fails is counted, and the next run tries again"() {
        given:
        def runner = new JobRunner(connected(connections), new Metrics(registry),
                job(name, Duration.ofMinutes(1), WithoutRedis.RUN) { throw new IllegalStateException('the job failed') })

        when:
        2.times { runner.run() }

        then:
        noExceptionThrown()
        registry.get('job.failures').tag('job', name).counter().count() == 2
    }

    def "two jobs with the same name stop the app"() {
        given:
        def jobs = (1..2).collect { job(name, Duration.ofMinutes(1), WithoutRedis.RUN) {} }

        when:
        new JobsConfig(jobs, connected(connections), new Metrics(registry)).configureTasks(new ScheduledTaskRegistrar())

        then:
        thrown(DuplicateJobNameException)
    }

    private JobRunner copy(StringRedisTemplate redis, String name, Duration every, WithoutRedis choice = WithoutRedis.SKIP) {
        new JobRunner(redis, new Metrics(registry), job(name, every, choice) { runs.incrementAndGet() })
    }

    private static Job job(String jobName, Duration time, WithoutRedis choice, Closure work) {
        new Job() {
            String name() { jobName }
            Duration every() { time }
            WithoutRedis withoutRedis() { choice }
            void run() { work() }
        }
    }

    private double turns(String result) {
        registry.get('job.turns').tags('job', name, 'result', result).counter().count()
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
