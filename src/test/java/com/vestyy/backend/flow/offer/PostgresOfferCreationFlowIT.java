package com.vestyy.backend.flow.offer;

import com.vestyy.backend.support.PostgresTestInitializer;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Runs offer creation, refusal history and concurrency flows against the production database engine. */
@ContextConfiguration(initializers = PostgresTestInitializer.class)
@Testcontainers(disabledWithoutDocker = true)
class PostgresOfferCreationFlowIT extends OfferCreationFlowIT {}
