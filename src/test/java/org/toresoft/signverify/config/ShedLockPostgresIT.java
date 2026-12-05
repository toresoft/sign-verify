/**
 * sign-verify Copyright (C) 2026 toresoft
 *
 * <p>This file is part of the "sign-verify" project.
 *
 * <p>This library is free software; you can redistribute it and/or modify it under the terms of the
 * GNU Lesser General Public License as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 *
 * <p>This library is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * <p>You should have received a copy of the GNU Lesser General Public License along with this
 * library; if not, write to the Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA 02110-1301 USA
 */
package org.toresoft.signverify.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The production LockProvider (JdbcTemplateLockProvider with database time) against a real
 * PostgreSQL and the shedlock table from the Flyway migrations. The rest of the suite runs on H2,
 * whose SQL dialect ShedLock handles separately.
 */
@Testcontainers
class ShedLockPostgresIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DriverManagerDataSource dataSource;
  private static LockProvider provider;

  @BeforeAll
  static void migrate() {
    dataSource =
        new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    provider = new SchedulerConfiguration().lockProvider(dataSource);
  }

  @Test
  void heldLockExcludesASecondHolderUntilReleased() {
    Optional<SimpleLock> first = provider.lock(config("exclusive", Duration.ZERO));
    assertThat(first).isPresent();
    assertThat(provider.lock(config("exclusive", Duration.ZERO))).isEmpty();

    first.get().unlock();
    Optional<SimpleLock> again = provider.lock(config("exclusive", Duration.ZERO));
    assertThat(again).isPresent();
    again.get().unlock();
  }

  @Test
  void lockAtLeastForKeepsTheLockAfterUnlock() {
    provider.lock(config("atLeast", Duration.ofMinutes(10))).orElseThrow().unlock();

    assertThat(provider.lock(config("atLeast", Duration.ZERO))).isEmpty();
  }

  @Test
  void lockRowRecordsTheHolder() {
    SimpleLock lock = provider.lock(config("recorded", Duration.ZERO)).orElseThrow();

    String lockedBy =
        new JdbcTemplate(dataSource)
            .queryForObject("SELECT locked_by FROM shedlock WHERE name = 'recorded'", String.class);
    assertThat(lockedBy).isNotBlank();
    lock.unlock();
  }

  private static LockConfiguration config(String name, Duration lockAtLeastFor) {
    return new LockConfiguration(Instant.now(), name, Duration.ofMinutes(30), lockAtLeastFor);
  }
}
