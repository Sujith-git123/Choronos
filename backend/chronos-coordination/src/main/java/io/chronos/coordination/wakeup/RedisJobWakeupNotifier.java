package io.chronos.coordination.wakeup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Publishes lightweight wakeup pings to Redis Pub/Sub.
 * Any Redis outage is logged and swallowed safely so durable job persistence is unaffected.
 */
public final class RedisJobWakeupNotifier implements JobWakeupNotifier {
    private static final Logger log = LoggerFactory.getLogger(RedisJobWakeupNotifier.class);

    private final StringRedisTemplate redisTemplate;

    public RedisJobWakeupNotifier(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void notifyJobsAvailable() {
        try {
            redisTemplate.convertAndSend(CHANNEL, "1");
        } catch (RuntimeException e) {
            log.warn("Redis wakeup publish failed; workers will discover jobs via PostgreSQL poll fallback: {}",
                    e.getMessage());
        }
    }
}
