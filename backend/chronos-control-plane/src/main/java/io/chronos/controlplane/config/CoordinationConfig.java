package io.chronos.controlplane.config;

import io.chronos.coordination.CoordinationRepository;
import io.chronos.coordination.LeaseReaperService;
import io.chronos.coordination.jdbc.JdbcCoordinationRepository;
import io.chronos.coordination.wakeup.JobWakeupNotifier;
import io.chronos.coordination.wakeup.NoOpJobWakeupNotifier;
import io.chronos.coordination.wakeup.RedisJobWakeupNotifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
@EnableScheduling
public class CoordinationConfig {

    @Bean
    @ConditionalOnProperty(prefix = "chronos.redis", name = "enabled", havingValue = "true")
    public JobWakeupNotifier redisWakeupNotifier(StringRedisTemplate redisTemplate) {
        return new RedisJobWakeupNotifier(redisTemplate);
    }

    @Bean
    @ConditionalOnMissingBean(JobWakeupNotifier.class)
    public JobWakeupNotifier noOpWakeupNotifier() {
        return new NoOpJobWakeupNotifier();
    }

    @Bean
    @ConditionalOnProperty(prefix = "chronos.reaper", name = "enabled", havingValue = "true")
    public CoordinationRepository coordinationRepository(
            NamedParameterJdbcTemplate namedJdbc,
            JdbcTemplate jdbc,
            PlatformTransactionManager txManager
    ) {
        return new JdbcCoordinationRepository(namedJdbc, jdbc, new TransactionTemplate(txManager));
    }

    @Bean
    @ConditionalOnProperty(prefix = "chronos.reaper", name = "enabled", havingValue = "true")
    public LeaseReaperService leaseReaperService(
            CoordinationRepository coordinationRepository,
            @Value("${chronos.reaper.batch-size:50}") int batchSize,
            @Value("${chronos.reaper.stale-worker-seconds:30}") int staleWorkerSeconds
    ) {
        return new LeaseReaperService(coordinationRepository, batchSize, staleWorkerSeconds);
    }

    @Bean
    @ConditionalOnProperty(prefix = "chronos.reaper", name = "enabled", havingValue = "true")
    public ScheduledReaperTrigger scheduledReaperTrigger(LeaseReaperService reaperService) {
        return new ScheduledReaperTrigger(reaperService);
    }

    public static final class ScheduledReaperTrigger {
        private final LeaseReaperService reaperService;

        public ScheduledReaperTrigger(LeaseReaperService reaperService) {
            this.reaperService = reaperService;
        }

        @Scheduled(fixedDelayString = "${chronos.reaper.interval-ms:5000}")
        public void run() {
            reaperService.reapOnce();
        }
    }
}
