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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.toresoft.signverify.IsolatedDbTest;
import org.toresoft.signverify.adapter.dss.DssValidatorAdapter;
import org.toresoft.signverify.domain.exception.AppException;
import org.toresoft.signverify.domain.exception.Errors;
import org.toresoft.signverify.domain.port.ExtractionPort;
import org.toresoft.signverify.domain.port.SignatureValidatorPort;
import org.toresoft.signverify.domain.port.ValidationRequest;

/**
 * Guards the Resilience4j Spring Boot integration: the {@code resilience4j.circuitbreaker} block in
 * application.yaml must reach the registry, and the {@code @CircuitBreaker} aspect must wrap the
 * DSS adapters so an open circuit short-circuits to their fallbacks. A starter that no longer hooks
 * into Spring Boot would leave every other test green while silently disabling both.
 */
@IsolatedDbTest
class CircuitBreakerWiringIT {

  private static final byte[] GARBAGE = "not a signed document".getBytes();

  @Autowired private CircuitBreakerRegistry registry;
  // The @Primary port is TsdAwareValidatorAdapter, an unannotated decorator: the circuit breaker
  // sits on the DssValidatorAdapter it delegates to.
  @Autowired private DssValidatorAdapter dssValidator;
  @Autowired private SignatureValidatorPort validator;
  @Autowired private ExtractionPort extraction;

  @AfterEach
  void closeCircuits() {
    registry.circuitBreaker("dssValidator").transitionToClosedState();
    registry.circuitBreaker("dssExtraction").transitionToClosedState();
  }

  @Test
  void instanceConfigurationIsBoundFromApplicationYaml() {
    for (String name : Set.of("dssValidator", "dssExtraction")) {
      CircuitBreakerConfig cfg = registry.circuitBreaker(name).getCircuitBreakerConfig();
      assertThat(cfg.getFailureRateThreshold()).as(name).isEqualTo(50f);
      assertThat(cfg.getSlidingWindowSize()).as(name).isEqualTo(20);
      assertThat(cfg.getSlowCallDurationThreshold()).as(name).isEqualTo(Duration.ofSeconds(30));
      assertThat(cfg.getSlowCallRateThreshold()).as(name).isEqualTo(80f);
      assertThat(cfg.getPermittedNumberOfCallsInHalfOpenState()).as(name).isEqualTo(3);
      assertThat(cfg.getIgnoreExceptionPredicate().test(AppException.badRequest("x")))
          .as(name + " ignores AppException")
          .isTrue();
    }
  }

  @Test
  void validatorIsProxiedAndOpenCircuitRoutesToFallback() {
    assertThat(AopUtils.isAopProxy(dssValidator)).isTrue();
    registry.circuitBreaker("dssValidator").transitionToForcedOpenState();

    assertThatThrownBy(
            () -> validator.validate(new ValidationRequest(GARBAGE, "x.pdf", null, Set.of())))
        .isInstanceOfSatisfying(
            AppException.class,
            e -> {
              assertThat(e.getCode()).isEqualTo(Errors.DSS_UNAVAILABLE);
              assertThat(e.getDetail()).startsWith("dss circuit breaker open");
            });
  }

  @Test
  void extractionIsProxiedAndOpenCircuitRoutesToFallback() {
    assertThat(AopUtils.isAopProxy(extraction)).isTrue();
    registry.circuitBreaker("dssExtraction").transitionToForcedOpenState();

    assertThatThrownBy(() -> extraction.extract(GARBAGE, "x.p7m"))
        .isInstanceOfSatisfying(
            AppException.class,
            e -> {
              assertThat(e.getCode()).isEqualTo(Errors.DSS_UNAVAILABLE);
              assertThat(e.getDetail()).startsWith("dss extraction circuit breaker open");
            });
  }
}
