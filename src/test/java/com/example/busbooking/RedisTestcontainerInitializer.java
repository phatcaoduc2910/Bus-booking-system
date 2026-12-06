package com.example.busbooking;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Profiles;
import org.testcontainers.containers.GenericContainer;

public class RedisTestcontainerInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    private static GenericContainer<?> redis;

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        if (!context.getEnvironment().acceptsProfiles(Profiles.of("test"))) { return; }
        String externalHost = System.getenv("TEST_REDIS_HOST");
        if (externalHost != null && !externalHost.isBlank()) {
            TestPropertyValues.of("spring.data.redis.host=" + externalHost,
                    "spring.data.redis.port=${TEST_REDIS_PORT:6379}").applyTo(context.getEnvironment());
            return;
        }
        var container = getOrStartContainer();
        TestPropertyValues.of("spring.data.redis.host=" + container.getHost(),
                "spring.data.redis.port=" + container.getMappedPort(6379)).applyTo(context.getEnvironment());
    }

    private static synchronized GenericContainer<?> getOrStartContainer() {
        if (redis == null) {
            var container = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
            container.start();
            redis = container;
        }
        return redis;
    }
}
