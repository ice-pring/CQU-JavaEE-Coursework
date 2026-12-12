package labgate.service;

import java.sql.*;
import java.time.*;
import labgate.db.*;

public final class Audit {
  private final Clock clock;

  public Audit(Clock clock) {
    this.clock = clock;
  }

  public void append(
      Connection c,
      String actor,
      String action,
      String target,
      String outcome,
      String reason,
      String request)
      throws SQLException {
    append(c, actor, action, target, outcome, reason, request, "");
  }

  public void append(
      Connection c,
      String actor,
      String action,
      String target,
      String outcome,
      String reason,
      String request,
      String evidence)
      throws SQLException {
    String safe = reason == null ? "" : reason.replaceAll("[\\r\\n\\t]", " ");
    if (safe.length() > 500) safe = safe.substring(0, 500);
    Sql.update(
        c,
        "INSERT INTO"
            + " audit_entry(time_text,actor_id,action_code,target_id,outcome,reason,request_id,policy_revision,evidence)"
            + " VALUES(?,?,?,?,?,?,?,?,?)",
        clock.instant().toString(),
        actor == null ? "anonymous" : actor,
        action,
        target,
        outcome,
        safe,
        request,
        Database.version(c),
        evidence);
  }
}
