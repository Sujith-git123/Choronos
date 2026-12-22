package io.chronos.worker;

import io.chronos.coordination.CoordinationRepository;
import io.chronos.coordination.jdbc.JdbcCoordinationRepository;
import io.chronos.execution.JobExecutionEngine;
import io.chronos.execution.JobHandlerRegistry;
import io.chronos.execution.handler.BuiltInHandlers;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@SpringBootApplication
@EnableConfigurationProperties(WorkerProperties.class)
public class ChronosWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChronosWorkerApplication.class, args);
    }

    @Bean
    public Clock systemClock() {
        return Clock.systemUTC();
    }

    @Bean
    public JobHandlerRegistry jobHandlerRegistry() {
        return new JobHandlerRegistry(BuiltInHandlers.all());
    }

    @Bean
    public JobExecutionEngine jobExecutionEngine(JobHandlerRegistry registry) {
        return new JobExecutionEngine(registry);
    }

    @Bean
    public CoordinationRepository coordinationRepository(
            NamedParameterJdbcTemplate namedJdbc,
            JdbcTemplate jdbc,
            PlatformTransactionManager txManager
    ) {
        return new JdbcCoordinationRepository(namedJdbc, jdbc, new TransactionTemplate(txManager));
    }

    @Bean
    public WorkerRuntimeService workerRuntimeService(
            WorkerProperties props,
            CoordinationRepository coordinationRepository,
            JobExecutionEngine executionEngine,
            Clock clock
    ) {
        return new WorkerRuntimeService(props, coordinationRepository, executionEngine, clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = "chronos.worker", name = "redis-wakeup-enabled", havingValue = "true")
    public RedisMessageListenerContainer wakeupListenerContainer(
            RedisConnectionFactory connectionFactory,
            WorkerRuntimeService workerRuntimeService
    ) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                (message, pattern) -> workerRuntimeService.triggerImmediateClaim(),
                new ChannelTopic(io.chronos.coordination.wakeup.JobWakeupNotifier.CHANNEL)
        );
        container.setErrorHandler(err ->
                org.slf4j.LoggerFactory.getLogger(ChronosWorkerApplication.class)
                        .warn("Redis wakeup listener error; polling fallback active: {}", err.getMessage()));
        return container;
    }
}
