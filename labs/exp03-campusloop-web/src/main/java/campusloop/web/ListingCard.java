package campusloop.web;

import campusloop.domain.Listing;
import campusloop.matching.MatchScore;
import campusloop.matching.MatchScorer;
import campusloop.matching.ScoreComponent;

// 页面只读取已经计算完成的展示值，排序仍使用原始分数。
public record ListingCard(Listing listing, boolean favorite, MatchScore score) {
  public Listing getListing() {
    return listing;
  }

  public boolean isFavorite() {
    return favorite;
  }

  public boolean isScored() {
    return score != null;
  }

  public String getScoreText() {
    return score == null ? "" : score.totalText();
  }

  public String getBreakdown() {
    return score == null ? "" : score.breakdownText();
  }

  public String getPriceContribution() {
    return contribution(ScoreComponent.PRICE);
  }

  public String getConditionContribution() {
    return contribution(ScoreComponent.CONDITION);
  }

  public String getLocationContribution() {
    return contribution(ScoreComponent.LOCATION);
  }

  private String contribution(ScoreComponent component) {
    if (score == null) return "";
    var value = score.displayContributions().get(component);
    return value == null ? "—" : MatchScorer.format(value);
  }
}
