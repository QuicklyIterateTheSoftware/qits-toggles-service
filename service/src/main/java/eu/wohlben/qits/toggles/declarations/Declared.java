package eu.wohlben.qits.toggles.declarations;

import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;

/**
 * <b>Every toggle there is</b>, one producer field each, collected by CDI ({@link Declarations}).
 * Adding a field here and releasing is how a toggle comes to exist; deleting it and releasing is
 * how it is retired (the startup reconcile deletes it with its rules and freezes). A consumer that
 * evaluates a toggle declares a consumer pact for {@code GET /toggles/api/toggle/<slug>/boolean},
 * which is how the retirement run knows the toggle is still used.
 */
@Dependent
public class Declared {

  /**
   * The smoke toggle: proves evaluation live, and, since no consumer's pact uses it, the
   * retirement run's removal ticket proves the retirement live too.
   */
  @Produces
  static final Toggle TOGGLES_SMOKE =
      Toggle.bool("toggles-smoke")
          .description(
              "Smoke toggle of qits-toggles itself: proves evaluation and, since no pact uses it,"
                  + " retirement live.")
          .defaultValue(false);

  // --- the githost move to Go (epic qits-3133, qits-3142) -----------------------------------------
  // Four stages, flipped in this order and each back on its own. While one is off, its consumers
  // use the Java githost exactly as before. Removal ticket: qits-3168, after the cutover qits-3154.

  /** Stage 1: CI slot clones and fetches, and the runner-node mirror's upstream. */
  @Produces
  static final Toggle GITHOST_GO_CI_READS =
      Toggle.bool("githost-go-ci-reads")
          .description(
              "Stage 1 of the githost move (qits-3133): CI slots clone and fetch from the Go"
                  + " githost, and so does the runner-node mirror. Removed by qits-3168.")
          .defaultValue(false);

  /** Stage 2: every service's REST reads of githost. */
  @Produces
  static final Toggle GITHOST_GO_API_READS =
      Toggle.bool("githost-go-api-reads")
          .description(
              "Stage 2 of the githost move (qits-3133): services read githost's REST API (CI"
                  + " config, deployment specs, maintenance, release reads, code pages) from the Go"
                  + " githost. Removed by qits-3168.")
          .defaultValue(false);

  /** Stage 3: workspace, agent and desk clones and fetches. */
  @Produces
  static final Toggle GITHOST_GO_AGENT_READS =
      Toggle.bool("githost-go-agent-reads")
          .description(
              "Stage 3 of the githost move (qits-3133): workspaces, agents and the desk clone and"
                  + " fetch from the Go githost. Removed by qits-3168.")
          .defaultValue(false);

  /** Stage 4: git pushes and every repository-changing API call. */
  @Produces
  static final Toggle GITHOST_GO_WRITES =
      Toggle.bool("githost-go-writes")
          .description(
              "Stage 4 of the githost move (qits-3133): git pushes and every repository-changing"
                  + " API call go to the Go githost. Removed by qits-3168.")
          .defaultValue(false);
}
