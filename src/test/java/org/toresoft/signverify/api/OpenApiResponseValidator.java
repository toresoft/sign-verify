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

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultMatcher;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Checks a response against the contract in {@code openapi/openapi.yaml}: the status must be
 * documented for the request's path and method, the content type for that status, and the body must
 * satisfy the response schema (OpenAPI 3.0 dialect, {@code $ref}s resolved within the spec).
 */
final class OpenApiResponseValidator {

  static final String SPEC = "openapi/openapi.yaml";

  private static final SchemaRegistry REGISTRY =
      SchemaRegistry.withDefaultDialect(Dialects.getOpenApi30());
  private static final JsonNode SPEC_TREE = loadSpec();

  private OpenApiResponseValidator() {}

  /** MockMvc matcher: fails with every contract violation found in the response. */
  static ResultMatcher matchesSpec() {
    return result -> {
      MockHttpServletResponse res = result.getResponse();
      List<String> problems =
          validate(
              result.getRequest().getMethod(),
              result.getRequest().getRequestURI(),
              res.getStatus(),
              res.getContentType(),
              res.getContentAsString());
      if (!problems.isEmpty()) {
        throw new AssertionError(
            "Response does not match " + SPEC + ":\n - " + String.join("\n - ", problems));
      }
    };
  }

  /** Returns the contract violations of one response; empty when it matches the spec. */
  static List<String> validate(
      String method, String requestPath, int status, String contentType, String body) {
    String op = method.toLowerCase(Locale.ROOT);
    Map.Entry<String, JsonNode> pathItem = findPath(requestPath);
    if (pathItem == null) return List.of("path " + requestPath + " is not documented");
    String where = method + " " + pathItem.getKey();

    JsonNode responses = pathItem.getValue().path(op).get("responses");
    if (responses == null) return List.of(where + " is not documented");

    String statusKey = String.valueOf(status);
    if (!responses.has(statusKey)) statusKey = "default";
    JsonNode response = responses.get(statusKey);
    if (response == null) return List.of(where + ": status " + status + " is not documented");
    String responsePointer =
        "/paths/" + escape(pathItem.getKey()) + "/" + op + "/responses/" + statusKey;
    if (response.has("$ref")) {
      // Shared response object, e.g. '#/components/responses/NotFound'.
      responsePointer = response.get("$ref").asString().substring(1);
      response = SPEC_TREE.at(responsePointer);
    }

    JsonNode content = response.get("content");
    if (content == null) {
      return body == null || body.isEmpty()
          ? List.of()
          : List.of(where + " " + status + ": a body is returned but none is documented");
    }
    if (contentType == null) {
      return List.of(where + " " + status + ": the response has no content type");
    }
    MediaType parsed = MediaType.parseMediaType(contentType);
    String mediaType = parsed.getType() + "/" + parsed.getSubtype();
    JsonNode media = content.get(mediaType);
    if (media == null) {
      return List.of(where + " " + status + ": content type " + mediaType + " is not documented");
    }
    if (!media.has("schema")) return List.of();

    String schemaPointer = responsePointer + "/content/" + escape(mediaType) + "/schema";
    // Braces of templated paths are not valid in an IRI fragment: percent-encode them.
    String fragment = schemaPointer.replace("{", "%7B").replace("}", "%7D");
    List<String> problems = new ArrayList<>();
    REGISTRY
        .getSchema(SchemaLocation.of("classpath:" + SPEC + "#" + fragment))
        .validate(body, InputFormat.JSON)
        .forEach(e -> problems.add(where + " " + status + ": " + e.getMessage()));
    return problems;
  }

  private static Map.Entry<String, JsonNode> findPath(String requestPath) {
    for (Map.Entry<String, JsonNode> e : SPEC_TREE.get("paths").properties()) {
      if (e.getKey().equals(requestPath)) return e;
    }
    for (Map.Entry<String, JsonNode> e : SPEC_TREE.get("paths").properties()) {
      if (templateToRegex(e.getKey()).matcher(requestPath).matches()) return e;
    }
    return null;
  }

  private static Pattern templateToRegex(String template) {
    StringBuilder regex = new StringBuilder();
    for (String part : template.split("\\{[^/}]+}", -1)) {
      if (!regex.isEmpty()) regex.append("[^/]+");
      regex.append(Pattern.quote(part));
    }
    return Pattern.compile(regex.toString());
  }

  /** JSON Pointer reference token escaping (RFC 6901). */
  private static String escape(String token) {
    return token.replace("~", "~0").replace("/", "~1");
  }

  private static JsonNode loadSpec() {
    try (InputStream in =
        OpenApiResponseValidator.class.getClassLoader().getResourceAsStream(SPEC)) {
      if (in == null) throw new IllegalStateException(SPEC + " not found on the classpath");
      return new YAMLMapper().readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
