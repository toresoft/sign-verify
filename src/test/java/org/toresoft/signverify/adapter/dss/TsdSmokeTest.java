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
package org.toresoft.signverify.adapter.dss;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.toresoft.signverify.domain.model.ApiKey;
import org.toresoft.signverify.domain.model.Role;
import org.toresoft.signverify.domain.port.PasswordHasherPort;
import org.toresoft.signverify.persistence.ApiKeyRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class TsdSmokeTest {

  @Autowired private RestTestClient rest;
  @Autowired private ApiKeyRepository keys;
  @Autowired private PasswordHasherPort hasher;

  private String apiKey;

  @BeforeEach
  void setUp() {
    apiKey = "sv_tsdsmk01_abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKL";
    ApiKey k = new ApiKey();
    k.setId(UUID.randomUUID());
    k.setName("tsd-smoke-" + UUID.randomUUID());
    k.setKeyPrefix("tsdsmk01");
    k.setKeyHash(hasher.hash(apiKey));
    k.setRole(Role.STANDARD);
    k.setEnabled(true);
    k.setCreatedAt(Instant.now());
    keys.save(k);
  }

  @Test
  void tsd_verification_endpoint_returns_200() throws Exception {
    byte[] tsdBytes =
        new ClassPathResource("assets/tsd/sample-rfc5544.tsd").getInputStream().readAllBytes();

    MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
    body.add(
        "file",
        new org.springframework.mock.web.MockMultipartFile(
                "file", "sample-rfc5544.tsd", "application/octet-stream", tsdBytes)
            .getResource());
    body.add("metadata", "{\"reports\":[\"simple\"]}");

    EntityExchangeResult<String> response =
        rest.post()
            .uri("/api/v1/verifications")
            .header("X-API-Key", apiKey)
            .contentType(MediaType.MULTIPART_FORM_DATA)
            .body(body)
            .exchange()
            .returnResult(String.class);

    assertThat(response.getStatus())
        .as("TSD verification should return 200, not a parse/auth error")
        .isEqualTo(HttpStatus.OK);

    String responseBody = response.getResponseBody();
    assertThat(responseBody).isNotNull();
    assertThat(responseBody).contains("\"indication\"");
    assertThat(responseBody).contains("\"signatureFormat\"");
  }
}
