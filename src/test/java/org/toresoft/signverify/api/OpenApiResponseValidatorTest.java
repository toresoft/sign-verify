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
package org.toresoft.signverify.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The contract checker must reject what the spec does not allow, or it guards nothing. */
class OpenApiResponseValidatorTest {

  private static final String JSON = "application/json";

  @Test
  void acceptsADocumentedResponse() {
    assertThat(
            OpenApiResponseValidator.validate(
                "GET", "/actuator/health", 200, JSON, "{\"status\":\"UP\",\"groups\":[\"x\"]}"))
        .isEmpty();
  }

  @Test
  void acceptsTheActuatorMediaTypeWithParameters() {
    assertThat(
            OpenApiResponseValidator.validate(
                "GET",
                "/actuator/health",
                200,
                "application/vnd.spring-boot.actuator.v3+json;charset=UTF-8",
                "{\"status\":\"UP\"}"))
        .isEmpty();
  }

  @Test
  void rejectsABodyThatBreaksTheReferencedSchema() {
    assertThat(
            OpenApiResponseValidator.validate(
                "GET", "/actuator/health", 200, JSON, "{\"status\":\"SIDEWAYS\"}"))
        .singleElement()
        .asString()
        .contains("GET /actuator/health 200");
    assertThat(OpenApiResponseValidator.validate("GET", "/actuator/health", 200, JSON, "{}"))
        .isNotEmpty();
  }

  @Test
  void resolvesSharedResponsesOnTemplatedPaths() {
    String keyPath = "/api/v1/api-keys/123e4567-e89b-12d3-a456-426614174000";
    String problem = "application/problem+json";
    assertThat(
            OpenApiResponseValidator.validate(
                "PATCH", keyPath, 404, problem, "{\"code\":\"resource.not-found\",\"status\":404}"))
        .isEmpty();
    assertThat(
            OpenApiResponseValidator.validate(
                "PATCH", keyPath, 404, problem, "{\"status\":\"not-a-number\"}"))
        .singleElement()
        .asString()
        .startsWith("PATCH /api/v1/api-keys/{id} 404: ");
  }

  @Test
  void rejectsAnUndocumentedStatus() {
    assertThat(
            OpenApiResponseValidator.validate(
                "GET", "/actuator/health", 418, JSON, "{\"status\":\"UP\"}"))
        .containsExactly("GET /actuator/health: status 418 is not documented");
  }

  @Test
  void rejectsAnUndocumentedContentType() {
    assertThat(
            OpenApiResponseValidator.validate("GET", "/actuator/health", 503, "text/plain", "DOWN"))
        .containsExactly("GET /actuator/health 503: content type text/plain is not documented");
  }

  @Test
  void rejectsAnUndocumentedPath() {
    assertThat(OpenApiResponseValidator.validate("GET", "/nope", 200, JSON, "{}"))
        .containsExactly("path /nope is not documented");
  }

  @Test
  void matchesTemplatedPaths() {
    String jobPath = "/api/v1/verifications/jobs/123e4567-e89b-12d3-a456-426614174000";
    assertThat(OpenApiResponseValidator.validate("GET", jobPath, 799, JSON, "{}"))
        .singleElement()
        .asString()
        .startsWith("GET /api/v1/verifications/jobs/{")
        .endsWith("status 799 is not documented");
  }
}
