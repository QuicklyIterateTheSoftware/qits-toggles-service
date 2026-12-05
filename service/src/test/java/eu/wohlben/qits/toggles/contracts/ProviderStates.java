package eu.wohlben.qits.toggles.contracts;

import eu.wohlben.qits.toggles.declarations.Declarations;
import eu.wohlben.qits.toggles.declarations.Toggle;
import eu.wohlben.qits.toggles.store.Rule;
import eu.wohlben.qits.toggles.store.ToggleStore;
import eu.wohlben.qits.toggles.support.ContractCallers;
import eu.wohlben.qits.toggles.support.FakePeers;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * <b>qits-toggles' provider states</b>: each one stages what one consumer situation needs and hands
 * back its parameters, {@code authorization} among them: the bearer the consumer's pact sends. Two
 * callers: {@link GoldenMasterRecordingTest} runs a state before each operation that names it, and
 * {@link ConsumerPactVerificationTest}'s {@code @State} methods delegate here.
 *
 * <ul>
 *   <li><b>{@code toggle <slug> is declared}</b> ({@link #declared}), one per declared toggle: the
 *       evaluation, asked by a platform service's own client ({@value #CONSUMER_BEARER}), so a
 *       consumer's pact names the slug it evaluates;
 *   <li>{@value #A_TOGGLE_SLUG_IS_NOT_DECLARED}: the evaluation's and the read's refusal;
 *   <li>{@value #A_TOGGLE_IS_DECLARED_ASKED_BY_AN_ADMIN}: the configuration doors, the smoke toggle
 *       {@value #SLUG} as a fresh declaration (version 0, its one STATIC rule), asked by a person
 *       holding {@code qits:admin} ({@value #ADMIN_BEARER});
 *   <li>{@value #A_TOGGLE_HAS_AN_OPEN_REMOVAL_TICKET_ASKED_BY_AN_ADMIN}: the list and read doors with
 *       the smoke toggle's usage set: last used at {@value #LAST_USED_AT} and its open removal
 *       ticket {@value #REMOVAL_TICKET}, asked by the same admin;
 *   <li>the rules door's refusals: {@value #A_TOGGLE_IS_DECLARED_SENT_MALFORMED_RULES_BY_AN_ADMIN}
 *       (400), {@value #A_TOGGLE_IS_DECLARED_ASKED_BY_AN_AGENT} (403) and {@value
 *       #A_TOGGLES_RULES_CHANGED_SINCE_AN_ADMIN_READ_THEM} (409);
 *   <li>{@value #A_TOGGLE_NO_DEPLOYED_PACT_HAS_USED_FOR_THREE_DAYS}: the retirement run, against
 *       {@link FakePeers}.
 * </ul>
 *
 * <p>Applying a state twice is the same state.
 */
@ApplicationScoped
public class ProviderStates {

  public static final String A_TOGGLE_IS_DECLARED_ASKED_BY_AN_ADMIN =
      "a toggle is declared, asked by an admin";

  /**
   * The list and read doors with a usage row: the smoke toggle redeclared fresh, last used at
   * {@value #LAST_USED_AT} and holding the open removal ticket {@value #REMOVAL_TICKET}, asked by
   * {@value #ADMIN_BEARER}. Every other state leaves every toggle without a usage row: {@link
   * #redeclare} deletes every toggle row, and {@code toggle_usage} goes with it (cascade).
   */
  public static final String A_TOGGLE_HAS_AN_OPEN_REMOVAL_TICKET_ASKED_BY_AN_ADMIN =
      "a toggle has an open removal ticket, asked by an admin";

  /** The fixed last use {@value #A_TOGGLE_HAS_AN_OPEN_REMOVAL_TICKET_ASKED_BY_AN_ADMIN} stages. */
  public static final String LAST_USED_AT = "2026-01-04T00:00:00Z";

  /** The open removal ticket {@value #A_TOGGLE_HAS_AN_OPEN_REMOVAL_TICKET_ASKED_BY_AN_ADMIN} holds. */
  public static final String REMOVAL_TICKET = "qits-1";

  /**
   * The evaluation's state for the smoke toggle, named the way every declared toggle's is (epic
   * qits-2542): {@code toggle <slug> is declared}, param {@code slug}, so a consumer's pact names
   * the slug it evaluates concretely. Asked by a platform service's own client ({@value
   * #CONSUMER_BEARER}), as a toggle's consumer evaluates it.
   */
  public static final String TOGGLE_TOGGLES_SMOKE_IS_DECLARED = "toggle toggles-smoke is declared";

  /** The evaluation's refusal: a slug nothing declares, asked by a service's own client. */
  public static final String A_TOGGLE_SLUG_IS_NOT_DECLARED = "a toggle slug is not declared";

  /** The slug {@value #A_TOGGLE_SLUG_IS_NOT_DECLARED} names. */
  public static final String UNDECLARED_SLUG = "no-such-toggle";

  /** The rules door's 403: a toggle is declared, and an agent without a configuring role asks. */
  public static final String A_TOGGLE_IS_DECLARED_ASKED_BY_AN_AGENT =
      "a toggle is declared, asked by an agent";

  /** The rules door's 400: an admin sends a list of the wrong shape. */
  public static final String A_TOGGLE_IS_DECLARED_SENT_MALFORMED_RULES_BY_AN_ADMIN =
      "a toggle is declared, sent malformed rules by an admin";

  /** The rules door's 409: the rules changed (version 1) since the admin read version 0. */
  public static final String A_TOGGLES_RULES_CHANGED_SINCE_AN_ADMIN_READ_THEM =
      "a toggle's rules changed since an admin read them";

  /**
   * The retirement run's state: the smoke toggle declared four days ago and never evaluated by a
   * deployed pact (qits-maintenance answers none, the ticket book is empty), asked by a platform
   * service's own client ({@value #CONSUMER_BEARER}, {@code qits:system}) as qits-orchestrator's gc
   * step asks.
   */
  public static final String A_TOGGLE_NO_DEPLOYED_PACT_HAS_USED_FOR_THREE_DAYS =
      "a toggle no deployed pact has used for three days, asked by a service";

  /** An agent's own token, holding no configuring role. */
  public static final String AGENT = "tok-project-agent-contract";

  /** The bearer {@link #AGENT} presents. */
  public static final String AGENT_BEARER = "Bearer contract-qits-agent";

  /**
   * The evaluation state of the declared toggle {@code slug}: {@code toggle <slug> is declared},
   * param {@code slug}. There is one per declared toggle, so a consumer's pact names the slug it
   * evaluates concretely; {@code DeclaredStatesTest} holds every declaration to its callback.
   */
  public static String declared(String slug) {
    return "toggle " + slug + " is declared";
  }

  /** The toggle the states stage: the smoke toggle, declared in this repository. */
  public static final String SLUG = "toggles-smoke";

  /** A person holding {@code qits:admin}, as qits-idp names one: by user id. */
  public static final String ADMIN = "00000000-0000-4000-8000-0000000000ad";

  /** The bearer {@link #ADMIN} presents. */
  public static final String ADMIN_BEARER = "Bearer contract-qits-admin";

  /** A platform service's own client in the suite: what a toggle's consumer evaluates as. */
  public static final String CONSUMER = "dev-qits-consumer";

  /** The bearer {@link #CONSUMER} presents. */
  public static final String CONSUMER_BEARER = "Bearer contract-qits-consumer";

  /** What a state hands back: its parameters, keys sorted, and no unique tokens. */
  public record Setup(Map<String, String> params) {
    public List<String> uniqueTokens() {
      return List.of();
    }
  }

  private final Map<String, Supplier<Setup>> states = new LinkedHashMap<>();

  @Inject ToggleStore store;

  @Inject Declarations declarations;

  @Inject FakePeers peers;

  @Inject
  @DataSource("toggles")
  AgroalDataSource toggles;

  public ProviderStates() {
    states.put(A_TOGGLE_IS_DECLARED_ASKED_BY_AN_ADMIN, this::aToggleIsDeclaredAskedByAnAdmin);
    states.put(
        A_TOGGLE_HAS_AN_OPEN_REMOVAL_TICKET_ASKED_BY_AN_ADMIN,
        this::aToggleHasAnOpenRemovalTicketAskedByAnAdmin);
    states.put(A_TOGGLE_SLUG_IS_NOT_DECLARED, this::aToggleSlugIsNotDeclared);
    states.put(A_TOGGLE_IS_DECLARED_ASKED_BY_AN_AGENT, this::aToggleIsDeclaredAskedByAnAgent);
    states.put(
        A_TOGGLE_IS_DECLARED_SENT_MALFORMED_RULES_BY_AN_ADMIN, this::aToggleIsDeclaredAskedByAnAdmin);
    states.put(
        A_TOGGLES_RULES_CHANGED_SINCE_AN_ADMIN_READ_THEM, this::aTogglesRulesChangedSinceAnAdminRead);
    states.put(
        A_TOGGLE_NO_DEPLOYED_PACT_HAS_USED_FOR_THREE_DAYS, this::aToggleNoDeployedPactHasUsedFor3Days);
  }

  /** One evaluation state per declared toggle, from the declarations themselves. */
  @PostConstruct
  void declaredToggles() {
    for (Toggle toggle : declarations.all()) {
      states.put(declared(toggle.slug()), () -> toggleIsDeclared(toggle.slug()));
    }
  }

  public Set<String> names() {
    return Collections.unmodifiableSet(states.keySet());
  }

  public Setup setUp(String state) {
    Supplier<Setup> setup = states.get(state);
    if (setup == null) {
      throw new IllegalArgumentException(
          "No provider state '" + state + "' — this provider answers for " + states.keySet());
    }
    return setup.get();
  }

  public Map<String, String> params(String state) {
    return setUp(state).params();
  }

  /** The state's slug: lower-cased, every run of non-alphanumerics replaced by {@code -}. */
  public static String slug(String state) {
    return state.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
  }

  /** Grant {@link #CONSUMER_BEARER} as a platform service's own client. */
  public static void grantConsumer() {
    ContractCallers.bearer(
        CONSUMER_BEARER,
        CONSUMER,
        Set.of("clients/" + CONSUMER, "qits:system"),
        Set.of("clients/" + CONSUMER, "qits:system"));
  }

  /** Grant {@link #ADMIN_BEARER} as a person holding {@code qits:admin}. */
  public static void grantAdmin() {
    ContractCallers.bearer(ADMIN_BEARER, ADMIN, Set.of("qits:admin"), Set.of("qits:admin"));
  }

  // --- the states ------------------------------------------------------------------------------

  private Setup aToggleIsDeclaredAskedByAnAdmin() {
    redeclare(SLUG);
    grantAdmin();
    Map<String, String> params = new TreeMap<>();
    params.put("authorization", ADMIN_BEARER);
    params.put("slug", SLUG);
    return new Setup(Collections.unmodifiableMap(params));
  }

  private Setup aToggleHasAnOpenRemovalTicketAskedByAnAdmin() {
    redeclare(SLUG);
    try (Connection db = toggles.getConnection();
        PreparedStatement usage =
            db.prepareStatement(
                "insert into toggles.toggle_usage (slug, last_used_at, removal_ticket)"
                    + " values (?, ?, ?) on conflict (slug) do update"
                    + " set last_used_at = excluded.last_used_at,"
                    + " removal_ticket = excluded.removal_ticket")) {
      usage.setString(1, SLUG);
      usage.setTimestamp(2, Timestamp.from(Instant.parse(LAST_USED_AT)));
      usage.setString(3, REMOVAL_TICKET);
      usage.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("could not stage the usage of " + SLUG, e);
    }
    grantAdmin();
    return params(ADMIN_BEARER, SLUG);
  }

  private Setup toggleIsDeclared(String slug) {
    redeclare(slug);
    grantConsumer();
    return params(CONSUMER_BEARER, slug);
  }

  private Setup aToggleSlugIsNotDeclared() {
    redeclare(SLUG);
    grantConsumer();
    return params(CONSUMER_BEARER, UNDECLARED_SLUG);
  }

  private Setup aToggleIsDeclaredAskedByAnAgent() {
    redeclare(SLUG);
    ContractCallers.bearer(AGENT_BEARER, AGENT, Set.of("qits:agent"), Set.of("qits:agent"));
    return params(AGENT_BEARER, SLUG);
  }

  private Setup aTogglesRulesChangedSinceAnAdminRead() {
    redeclare(SLUG);
    if (store.replaceRules(SLUG, 0, List.of(Rule.always(true))) != ToggleStore.Replaced.REPLACED) {
      throw new IllegalStateException("could not move " + SLUG + " to version 1");
    }
    grantAdmin();
    return params(ADMIN_BEARER, SLUG);
  }

  private Setup aToggleNoDeployedPactHasUsedFor3Days() {
    redeclare(SLUG);
    try (Connection db = toggles.getConnection();
        PreparedStatement age =
            db.prepareStatement(
                "update toggles.toggle set first_declared_at = now() - interval '4 days'")) {
      age.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("could not age the declared toggles", e);
    }
    grantConsumer();
    return params(CONSUMER_BEARER, SLUG);
  }

  private static Setup params(String authorization, String slug) {
    Map<String, String> params = new TreeMap<>();
    params.put("authorization", authorization);
    params.put("slug", slug);
    return new Setup(Collections.unmodifiableMap(params));
  }

  /**
   * The baseline every state starts from, whatever an earlier state did: every toggle row deleted
   * (its rules, freezes and usage go with it, by cascade) and reconciled again from the
   * declarations, so each declared toggle is back at version 0 with its one STATIC rule, first
   * declared now, with no usage row and no removal ticket; and {@link FakePeers} back to an empty
   * ticket book. Clearing only the slug a state names is not enough: the retirement run ages and
   * tickets every declared toggle, and a later state's list would carry those tickets (qits-3223).
   */
  private void redeclare(String slug) {
    try (Connection db = toggles.getConnection();
        PreparedStatement delete = db.prepareStatement("delete from toggles.toggle")) {
      delete.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("could not clear the toggles before staging " + slug, e);
    }
    store.reconcile(declarations.forReconcile());
    peers.reset();
  }
}
