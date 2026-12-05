package eu.wohlben.qits.toggles.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Two evaluations of one toggle in one call chain at once: the second must answer the first one's
 * freeze, not fail. It failed with "could not serialize access due to concurrent update" while the
 * freeze insert ran at the snapshot's repeatable-read level.
 */
@QuarkusTest
class ConcurrentFreezeTest {

  @Inject ToggleStore store;

  @Inject
  @DataSource("toggles")
  AgroalDataSource toggles;

  @Test
  void aFreezeCommittedWhileOursWaitsIsTheAnswer() throws Exception {
    String chain = "chain-" + UUID.randomUUID();
    CompletableFuture<Void> otherCommitted = new CompletableFuture<>();
    Optional<Boolean> answer =
        store.evaluate(
            "toggles-smoke",
            chain,
            rules -> {
              // The other evaluation inserts its freeze now and commits a moment later, while our
              // insert waits on its row.
              try {
                Connection other = toggles.getConnection();
                other.setAutoCommit(false);
                try (PreparedStatement insert =
                    other.prepareStatement(
                        "insert into toggles.toggle_freeze (slug, origin_trace_id, value, frozen_at)"
                            + " values ('toggles-smoke', ?, true, now())")) {
                  insert.setString(1, chain);
                  insert.executeUpdate();
                }
                CompletableFuture.runAsync(
                    () -> {
                      try (other) {
                        TimeUnit.MILLISECONDS.sleep(500);
                        other.commit();
                        otherCommitted.complete(null);
                      } catch (Exception e) {
                        otherCommitted.completeExceptionally(e);
                      }
                    });
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
              return false;
            });
    otherCommitted.get(10, TimeUnit.SECONDS);
    assertEquals(Optional.of(true), answer, "the freeze written first holds");
  }
}
