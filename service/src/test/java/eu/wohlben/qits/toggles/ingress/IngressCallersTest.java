package eu.wohlben.qits.toggles.ingress;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.vertx.core.http.HttpMethod;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * qits-toggles' callers through the gate (qits-3260), on 8080 (where the edge proxies) and on 443
 * (where they land after the cutover), each in the credential form its code sends:
 *
 * <ul>
 *   <li>qits-workspaces-goservice ({@code internal/drain/toggle.go}): its client-credentials JWT
 *       ({@code qits:system}) on {@code GET /toggles/api/toggle/workspaces-go/boolean}. It reads
 *       any answer but 200 as "off", so a wrong 401 would turn its drain off without an error.
 *   <li>qits-orchestrator's gc retirement step: a {@code qits:system} JWT on {@code POST
 *       /toggles/api/retirement/runs}.
 *   <li>The landing app ({@code toggles.operations.ts}): a person's JWT with CORS.
 *   <li>The {@code qits} CLI and its MCP service ({@code TogglesApi}): a person's JWT, or a {@code
 *       qits_tok_} in a container.
 *   <li>The deployer's probe: health, with no credential.
 * </ul>
 */
@QuarkusTest
@TestProfile(DirectIngressProfile.class)
class IngressCallersTest extends IngressCallers {

  private static final String TOGGLES = "/toggles/api/toggles";

  @Test
  void theGoWorkspacesServiceEvaluatesItsToggleWithItsServiceJwt() throws Exception {
    for (boolean ssl : PORTS) {
      Answer answer =
          send(
              ssl,
              HttpMethod.GET,
              "/toggles/api/toggle/workspaces-go/boolean",
              bearer(jwt("qits:system")));
      assertEquals(200, answer.status(), port(ssl) + ": " + answer.text());
    }
  }

  @Test
  void theRetirementRunPassesTheGateAndTheRouteJudgesTheRole() throws Exception {
    for (boolean ssl : PORTS) {
      // Only qits:system may start a run; a person's JWT passes the gate and the route says 403.
      Answer person =
          send(ssl, HttpMethod.POST, "/toggles/api/retirement/runs", bearer(jwt("qits:admin")));
      assertEquals(403, person.status(), port(ssl));
      Answer anonymous = send(ssl, HttpMethod.POST, "/toggles/api/retirement/runs", Map.of());
      assertEquals(401, anonymous.status(), port(ssl));
    }
  }

  @Test
  void theLandingPageReadsTheTogglesWithAPersonsJwt() throws Exception {
    for (boolean ssl : PORTS) {
      Answer preflight =
          send(
              ssl,
              HttpMethod.OPTIONS,
              TOGGLES,
              headers(
                  "Origin", LANDING,
                  "Access-Control-Request-Method", "GET",
                  "Access-Control-Request-Headers", "authorization"));
      assertEquals(204, preflight.status(), port(ssl));
      Answer read =
          send(ssl, HttpMethod.GET, TOGGLES, with(bearer(jwt("qits:admin")), "Origin", LANDING));
      assertEquals(200, read.status(), port(ssl) + ": " + read.text());
      assertEquals(LANDING, read.headers().get("Access-Control-Allow-Origin"), port(ssl));
    }
  }

  @Test
  void theCliReadsWithACommissionedToken() throws Exception {
    stubIntrospection("qits:agent");
    for (boolean ssl : PORTS) {
      Answer read = send(ssl, HttpMethod.GET, TOGGLES, bearer("qits_tok_agent-0001"));
      assertEquals(200, read.status(), port(ssl) + ": " + read.text());
    }
  }

  @Test
  void onlyHealthIsAnonymous() throws Exception {
    for (boolean ssl : PORTS) {
      assertEquals(
          200, send(ssl, HttpMethod.GET, "/toggles/q/health/ready", Map.of()).status(), port(ssl));
      assertEquals(401, send(ssl, HttpMethod.GET, TOGGLES, Map.of()).status(), port(ssl));
      assertEquals(
          401,
          send(ssl, HttpMethod.GET, "/toggles/api/toggle/workspaces-go/boolean", Map.of()).status(),
          port(ssl));
    }
  }

  @Test
  void aTlsRequestForAnotherNameIs421() throws Exception {
    assertEquals(
        421,
        send(
                true,
                HttpMethod.GET,
                "/toggles/q/health/ready",
                Map.of(),
                null,
                "mirror.qits.example.test")
            .status());
  }
}
