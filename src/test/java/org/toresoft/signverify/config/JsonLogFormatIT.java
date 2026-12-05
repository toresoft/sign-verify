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

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins the shape of the JSON log line produced by logback-spring.xml (logstash-logback-encoder):
 * log shippers and dashboards downstream key on these field names.
 */
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class JsonLogFormatIT {

  private static final Logger LOG = LoggerFactory.getLogger(JsonLogFormatIT.class);

  @Test
  void logLineCarriesTheExpectedFields(CapturedOutput output) {
    String marker = "json-log-format-" + UUID.randomUUID();
    MDC.put("jobId", "job-42");
    try {
      LOG.warn(marker, new IllegalStateException("boom"));
    } finally {
      MDC.remove("jobId");
    }

    String line = output.getOut().lines().filter(l -> l.contains(marker)).findFirst().orElseThrow();
    JsonNode json = JsonMapper.builder().build().readTree(line);

    assertThat(json.path("@timestamp").asString()).isNotBlank();
    assertThat(json.path("@version").asString()).isEqualTo("1");
    assertThat(json.path("level").asString()).isEqualTo("WARN");
    assertThat(json.path("thread_name").asString()).isEqualTo(Thread.currentThread().getName());
    assertThat(json.path("logger_name").asString()).isEqualTo(JsonLogFormatIT.class.getName());
    assertThat(json.path("message").asString()).isEqualTo(marker);
    assertThat(json.path("jobId").asString()).isEqualTo("job-42");
    assertThat(json.path("stack_trace").asString())
        .startsWith("java.lang.IllegalStateException: boom");
    assertThat(json.path("app").asString()).isEqualTo("sign-verify-2");
  }
}
