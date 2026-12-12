package labgate.service;

import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;

/** 设备和借用的用例服务；授权、状态和库存变动在同一短事务中验证。 */
public final class LabService {
  private final AccessGateway gate;
  private final AuthorizationEngine engine;
  private final Clock clock;

  public LabService(AccessGateway gate, AuthorizationEngine engine, Clock clock) {
    this.gate = gate;
    this.engine = engine;
    this.clock = clock;
  }

  public List<Asset> assets(Session s) {
    return gate.execute(
        s,
        "asset:read",
        "assets",
        c -> Target.catalog("ASSET"),
        c -> {
          PolicyState p = PolicyState.load(c);
          return Records.assets(c).stream()
              .filter(a -> engine.decide(p, s, "asset:read", a.target()).allowed())
              .toList();
        });
  }

  public List<Loan> loans(Session s) {
    return gate.execute(
        s,
        "loan:read",
        "loans",
        c -> Target.catalog("LOAN"),
        c -> {
          PolicyState p = PolicyState.load(c);
          return Records.loans(c).stream()
              .filter(l -> engine.decide(p, s, "loan:read", l.target()).allowed())
              .toList();
        });
  }

  public Loan detail(Session s, String id) {
    return gate.execute(
        s, "loan:read", id, c -> Records.loan(c, id).target(), c -> Records.loan(c, id));
  }

  public String request(Session s, String asset, String purpose) {
    Checks.text(purpose, "借用用途", 180);
    return gate.execute(
        s,
        "loan:apply",
        asset,
        c -> Records.asset(c, asset).target(),
        c -> {
          Asset a = Records.asset(c, asset);
          Checks.require(a.status().equals("AVAILABLE"), "ASSET_BUSY", "设备当前不可借用。");
          String id = Ids.next("B");
          Sql.update(
              c,
              "INSERT INTO loan VALUES(?,?,?,?,?,'SUBMITTED',?,1)",
              id,
              a.id(),
              s.userId(),
              a.labId(),
              purpose,
              clock.instant().toString());
          return id;
        });
  }

  public void approve(Session s, String loan) {
    transition(s, loan, "loan:approve", LoanState::approve, "RESERVED", "AVAILABLE");
  }

  public void reject(Session s, String loan) {
    transition(s, loan, "loan:approve", LoanState::reject, null, null);
  }

  public void issue(Session s, String loan) {
    transition(s, loan, "loan:issue", LoanState::issue, "BORROWED", "RESERVED");
  }

  public void giveBack(Session s, String loan) {
    transition(s, loan, "loan:return", LoanState::giveBack, "AVAILABLE", "BORROWED");
  }

  public void cancel(Session s, String loan) {
    gate.execute(
        s,
        "loan:cancel",
        loan,
        c -> Records.loan(c, loan).target(),
        c -> {
          Loan l = Records.loan(c, loan);
          LoanState next = LoanStates.of(l.status()).cancel();
          if (l.status().equals("APPROVED"))
            Checks.require(
                Sql.update(
                        c,
                        "UPDATE asset SET status='AVAILABLE',version=version+1 WHERE id=? AND"
                            + " status='RESERVED'",
                        l.assetId())
                    == 1,
                "INCONSISTENT_ASSET",
                "库存与申请状态不一致。");
          Sql.update(c, "UPDATE loan SET status=?,version=version+1 WHERE id=?", next.code(), loan);
          return null;
        });
  }

  private void transition(
      Session s,
      String id,
      String permission,
      Function<LoanState, LoanState> operation,
      String assetStatus,
      String expected) {
    gate.execute(
        s,
        permission,
        id,
        c -> Records.loan(c, id).target(),
        c -> {
          Loan l = Records.loan(c, id);
          LoanState next = operation.apply(LoanStates.of(l.status()));
          if (assetStatus != null)
            Checks.require(
                Sql.update(
                        c,
                        "UPDATE asset SET status=?,version=version+1 WHERE id=? AND status=?",
                        assetStatus,
                        l.assetId(),
                        expected)
                    == 1,
                "ASSET_BUSY",
                "设备已被其他申请占用，或库存状态不符。");
          Checks.require(
              Sql.update(
                      c,
                      "UPDATE loan SET status=?,version=version+1 WHERE id=? AND version=?",
                      next.code(),
                      id,
                      l.version())
                  == 1,
              "STALE_LOAN",
              "申请已变化，请刷新。");
          return null;
        });
  }

  public String createAsset(Session s, String name, String lab) {
    Checks.text(name, "设备名称", 80);
    String id = Ids.next("E");
    return gate.execute(
        s,
        "asset:manage",
        id,
        c -> Target.asset(id, lab),
        c -> {
          Checks.require(
              Sql.number(c, "SELECT COUNT(*) FROM lab WHERE id=?", lab) == 1,
              "NOT_FOUND",
              "实验室不存在。");
          Sql.update(c, "INSERT INTO asset VALUES(?,?,?,'AVAILABLE',1)", id, name, lab);
          return id;
        });
  }

  public void assetStatus(Session s, String id, boolean enabled) {
    gate.execute(
        s,
        "asset:manage",
        id,
        c -> Records.asset(c, id).target(),
        c -> {
          Asset a = Records.asset(c, id);
          Checks.require(
              Set.of("AVAILABLE", "DISABLED").contains(a.status()), "ASSET_BUSY", "设备被预留或借用时不能停用。");
          Sql.update(
              c,
              "UPDATE asset SET status=?,version=version+1 WHERE id=?",
              enabled ? "AVAILABLE" : "DISABLED",
              id);
          return null;
        });
  }

  public void renameAsset(Session s, String id, String name) {
    Checks.text(name, "设备名称", 80);
    gate.execute(
        s,
        "asset:manage",
        id,
        c -> Records.asset(c, id).target(),
        c -> {
          Sql.update(c, "UPDATE asset SET name=?,version=version+1 WHERE id=?", name, id);
          return null;
        });
  }

  public List<List<String>> labs(Session s) {
    return gate.execute(
        s,
        "asset:read",
        "labs",
        c -> Target.catalog("ASSET"),
        c ->
            Sql.list(
                c,
                "SELECT id,name FROM lab ORDER BY id",
                r -> List.of(r.getString(1), r.getString(2))));
  }

  public List<String> consistency(Session s) {
    return gate.global(
        s,
        "audit:read",
        "business-consistency",
        c -> {
          long mismatch =
              Sql.number(
                  c,
                  "SELECT COUNT(*) FROM asset a WHERE (a.status='RESERVED' AND (SELECT COUNT(*)"
                      + " FROM loan l WHERE l.asset_id=a.id AND l.status='APPROVED')<>1)"
                      + " OR(a.status='BORROWED' AND (SELECT COUNT(*) FROM loan l WHERE"
                      + " l.asset_id=a.id AND l.status='BORROWED')<>1) OR(a.status"
                      + " IN('AVAILABLE','DISABLED') AND EXISTS(SELECT 1 FROM loan l WHERE"
                      + " l.asset_id=a.id AND l.status IN('APPROVED','BORROWED')))");
          long tooMany =
              Sql.number(
                  c,
                  "SELECT COUNT(*) FROM(SELECT asset_id FROM loan WHERE status"
                      + " IN('APPROVED','BORROWED') GROUP BY asset_id HAVING COUNT(*)>1)");
          long labs =
              Sql.number(
                  c,
                  "SELECT COUNT(*) FROM loan l JOIN asset a ON l.asset_id=a.id WHERE"
                      + " l.lab_id<>a.lab_id");
          return List.of(
              (mismatch == 0 ? "通过" : "失败") + " · 库存与占用状态对应",
              (tooMany == 0 ? "通过" : "失败") + " · 每台设备最多一个已审批/借用中的申请",
              (labs == 0 ? "通过" : "失败") + " · 申请与设备所属实验室一致");
        });
  }
}
