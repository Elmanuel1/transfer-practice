package com.example.transfers.clients

import org.springframework.dao.DataAccessException
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.ValueOperations
import spock.lang.AutoCleanup
import spock.lang.Requires
import spock.lang.Specification

import java.time.Duration

class RedisCacheSpec extends Specification {

    static final CacheFormat<Integer> NUMBERS = new CacheFormat<Integer>() {
        String write(Integer value) { value.toString() }
        Integer read(String text) { Integer.valueOf(text) }
    }

    // Nothing listens on port 1.
    @AutoCleanup('destroy')
    def connections = new LettuceConnectionFactory('localhost', 1)

    def "when Redis is down, every call says so, and why"() {
        given:
        def cache = cacheIn(connected(connections))

        expect:
        [cache.find('a'), cache.save('a', 1), cache.deleteAll(['a'])].every {
            it instanceof CacheResult.Unavailable && it.cause() instanceof DataAccessException
        }
    }

    def "#text in Redis is #result"() {
        given:
        def redis = Stub(StringRedisTemplate) {
            opsForValue() >> Stub(ValueOperations) { get('numbers:a') >> text }
        }

        expect:
        result.isInstance(cacheIn(redis).find('a'))

        where:
        text  | result
        '7'   | CacheResult.Found
        null  | CacheResult.Missing
        'abc' | CacheResult.Unreadable
    }

    def "a delete that works after #failures failures is #result.simpleName"() {
        given:
        def attempts = 0
        def redis = Stub(StringRedisTemplate) {
            delete(['numbers:a', 'numbers:b']) >> {
                if (++attempts <= failures) {
                    throw new RedisConnectionFailureException('down')
                }
                2L
            }
        }

        expect:
        result.isInstance(cacheIn(redis).deleteAll(['a', 'b']))
        attempts == tries

        where:
        failures || tries | result
        0        || 1     | CacheResult.Done
        1        || 2     | CacheResult.Done
        4        || 4     | CacheResult.Unavailable
    }

    // Runs in CI, and here when TEST_REDIS_URL has the address of a Redis.
    @Requires({ env.TEST_REDIS_URL })
    def "a value is kept for its time, until it is deleted, and two caches do not share keys"() {
        given:
        def address = URI.create(System.getenv('TEST_REDIS_URL'))
        connections = new LettuceConnectionFactory(address.host, address.port)
        def redis = connected(connections)
        def name = UUID.randomUUID().toString()
        def cache = cacheIn(redis, name)

        when:
        def saved = cache.save('a', 7)

        then:
        saved == new CacheResult.Done()
        cache.find('a') == new CacheResult.Found(7)
        cacheIn(redis, "$name-2").find('a') == new CacheResult.Missing()
        redis.getExpire("$name:a" as String) in 50L..60L

        when:
        def deleted = cache.deleteAll(['a'])

        then:
        deleted == new CacheResult.Done()
        cache.find('a') == new CacheResult.Missing()
    }

    private static Cache<Integer> cacheIn(StringRedisTemplate redis, String name = 'numbers') {
        new Caches(redis).create(name, Duration.ofSeconds(60), NUMBERS)
    }

    private static StringRedisTemplate connected(LettuceConnectionFactory connections) {
        connections.afterPropertiesSet()
        connections.start()
        new StringRedisTemplate(connections)
    }
}
