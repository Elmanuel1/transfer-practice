package com.example.transfers.config

import com.example.transfers.clients.RedisServer
import com.example.transfers.config.Job.WithoutRedis
import com.example.transfers.exception.DuplicateJobNameException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.beans.factory.ObjectProvider
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

    def "a run that takes longer than the lease keeps it, and no other copy starts"() {
        given: "a lease that a short pause of the computer does not end"
        def redis = connected(realRedis())
        def every = Duration.ofSeconds(2)
        def started = new CountDownLatch(1)
        def end = new CountDownLatch(1)
        def slow = new JobRunner(redis, new Metrics(registry), job(name, every, WithoutRedis.SKIP) {
            runs.incrementAndGet()
            started.countDown()
            end.await()
        })
        def other = copy(redis, name, every)

        when:
        def running = Thread.start { slow.run() }
        assert started.await(10, TimeUnit.SECONDS)
        5.times { sleep(500); other.run() }
        end.countDown()
        running.join()

        then:
        runs.get() == 1
        turns('held-by-another-copy') == 5
        lostRenewals() == 0

        when: "it is not renewed after the run"
        sleep(2000)
        other.run()

        then:
        runs.get() == 2

        cleanup:
        end.countDown()
    }

    def "a run that lost its lease leaves that of the other copy alone, and is counted"() {
        given:
        def redis = connected(realRedis())
        def key = "job-lease:$name" as String

        when:
        new JobRunner(redis, new Metrics(registry), job(name, Duration.ofMillis(500), WithoutRedis.SKIP) {
            redis.opsForValue().set(key, 'another copy', Duration.ofHours(1))
            sleep(400)
        }).run()

        then:
        lostRenewals() >= 1
        redis.opsForValue().get(key) == 'another copy'
        redis.getExpire(key) > 3500

        cleanup:
        redis.delete(key)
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
        def jobs = Stub(ObjectProvider) { stream() >> (1..2).collect { job(name, Duration.ofMinutes(1), WithoutRedis.RUN) {} }.stream() }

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

    private double lostRenewals() {
        registry.get('job.lease.renewal.failures').tag('job', name).counter().count()
    }

    private LettuceConnectionFactory realRedis() {
        connections = new LettuceConnectionFactory(RedisServer.host, RedisServer.port)
    }

    private static StringRedisTemplate connected(LettuceConnectionFactory connections) {
        connections.afterPropertiesSet()
        connections.start()
        new StringRedisTemplate(connections)
    }
}
