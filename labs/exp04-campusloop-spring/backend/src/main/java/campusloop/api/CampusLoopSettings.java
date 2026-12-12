package campusloop.api;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("campusloop")
public record CampusLoopSettings(Path dataRoot, boolean demo) {
  public Path dataDirectory() {
    return dataRoot.toAbsolutePath().normalize().resolve(demo ? "demo" : "data");
  }
}
