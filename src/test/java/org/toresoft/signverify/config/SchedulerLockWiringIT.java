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

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.toresoft.signverify.IsolatedDbTest;
import org.toresoft.signverify.application.JobCleanupScheduler;

/**
 * Guards the ShedLock Spring integration: a {@code @SchedulerLock} method called through its bean
 * must take the lock in the shedlock table, and must not take it while another node holds it. A
 * ShedLock release that stops intercepting would leave every other test green while letting each
 * instance run the scheduled jobs concurrently.
 */
@IsolatedDbTest
class SchedulerLockWiringIT {

  @Autowired private JobCleanupScheduler cleanup;
  @Autowired private JdbcTemplate jdbc;

  // ShedLock remembers which lock rows it has already created and from then on only UPDATEs
  // them, so a row must never be deleted behind its back: each test rewrites it instead.
  private void setLock(String lockedBy, Instant until) {
    jdbc.update("DELETE FROM shedlock WHERE name = 'jobCleanup'");
    jdbc.update(
        "INSERT INTO shedlock (name, lock_until, locked_at, locked_by) VALUES (?, ?, ?, ?)",
        "jobCleanup",
        Timestamp.from(until),
        Timestamp.from(Instant.now().minus(2, ChronoUnit.HOURS)),
        lockedBy);
  }

  private Map<String, Object> lockRow() {
    return jdbc.queryForMap("SELECT * FROM shedlock WHERE name = 'jobCleanup'");
  }

  @Test
  void scheduledMethodTakesAFreeLock() {
    assertThat(AopUtils.isAopProxy(cleanup)).as("JobCleanupScheduler is proxied").isTrue();
    setLock("stale-node", Instant.now().minus(1, ChronoUnit.HOURS));

    cleanup.cleanup();

    assertThat((String) lockRow().get("locked_by")).isNotBlank().isNotEqualTo("stale-node");
  }

  @Test
  void lockHeldByAnotherNodeIsRespected() {
    Instant until = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
    setLock("other-node", until);

    cleanup.cleanup();

    assertThat(lockRow().get("locked_by")).isEqualTo("other-node");
    assertThat(((Timestamp) lockRow().get("lock_until")).toInstant()).isEqualTo(until);
  }
}
