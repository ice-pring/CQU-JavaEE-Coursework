package campusloop.jobs;

import java.io.IOException;

// 明确的缺失或内容不符与临时IO失败分开处理。
public final class ArtifactInvalid extends IOException {
  private static final long serialVersionUID = 1L;

  public ArtifactInvalid(String message) {
    super(message);
  }
}
