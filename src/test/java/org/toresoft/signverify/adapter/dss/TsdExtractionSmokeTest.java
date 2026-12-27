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
import org.toresoft.signverify.domain.port.ExtractionPort;
import org.toresoft.signverify.domain.port.PasswordHasherPort;
import org.toresoft.signverify.persistence.ApiKeyRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class TsdExtractionSmokeTest {

  @Autowired private RestTestClient rest;
  @Autowired private ExtractionPort extractor;
  @Autowired private ApiKeyRepository keys;
  @Autowired private PasswordHasherPort hasher;

  private String apiKey;

  @BeforeEach
  void setUp() {
    apiKey = "sv_tsdext01_abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKL";
    ApiKey k = new ApiKey();
    k.setId(UUID.randomUUID());
    k.setName("tsd-extraction-" + UUID.randomUUID());
    k.setKeyPrefix("tsdext01");
    k.setKeyHash(hasher.hash(apiKey));
    k.setRole(Role.STANDARD);
    k.setEnabled(true);
    k.setCreatedAt(Instant.now());
    keys.save(k);
    System.out.println("[TsdExtractionSmokeTest] extractor=" + extractor.getClass().getName());
  }

  @Test
  void tsd_extraction_endpoint_extracts_wrapper_content() throws Exception {
    byte[] tsdBytes =
        new ClassPathResource("assets/tsd/sample-rfc5544.tsd").getInputStream().readAllBytes();

    MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
    body.add(
        "file",
        new org.springframework.mock.web.MockMultipartFile(
                "file", "sample-rfc5544.tsd", "application/octet-stream", tsdBytes)
            .getResource());

    EntityExchangeResult<String> response = extract(body);

    System.out.println("[TsdExtractionSmokeTest] status=" + response.getStatus());
    System.out.println("[TsdExtractionSmokeTest] body=" + response.getResponseBody());

    assertThat(response.getStatus())
        .as("TSD extraction via RecursiveExtractionAdapter")
        .isEqualTo(HttpStatus.OK);

    assertThat(response.getResponseBody()).isNotNull().isNotEmpty();

    // Regression: the extraction endpoint streams via StreamingResponseBody, whose completion
    // triggers an ASYNC dispatch through the security filter chain. If the API-key filter does
    // not persist the security context for that dispatch, the server throws after the response
    // is committed and aborts the keep-alive connection, breaking the NEXT request on it.
    EntityExchangeResult<String> followUp = extract(body);
    assertThat(followUp.getStatus())
        .as("keep-alive connection must survive the streaming response's async dispatch")
        .isEqualTo(HttpStatus.OK);
  }

  private EntityExchangeResult<String> extract(MultiValueMap<String, Object> body) {
    return rest.post()
        .uri("/api/v1/extractions")
        .header("X-API-Key", apiKey)
        .contentType(MediaType.MULTIPART_FORM_DATA)
        .body(body)
        .exchange()
        .returnResult(String.class);
  }
}
