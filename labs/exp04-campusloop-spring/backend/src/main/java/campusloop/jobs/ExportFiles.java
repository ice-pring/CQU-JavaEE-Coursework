package campusloop.jobs;

import java.io.*;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

// 导出目录只接受服务器UUID令牌；文件可见性最终由任务发布状态控制。
public final class ExportFiles {
  public static final int MAX_BYTES = 16 * 1024 * 1024;
  private final Path root;

  public ExportFiles(Path root) throws IOException {
    this.root = root.toAbsolutePath().normalize();
    Files.createDirectories(this.root);
  }

  public Path part(String token) {
    return path(token, ".part");
  }

  public Path complete(String token) {
    return path(token, ".csv");
  }

  private Path path(String token, String suffix) {
    String canonical = UUID.fromString(token).toString();
    if (!canonical.equals(token)) throw new IllegalArgumentException("无效的导出令牌");
    Path file = root.resolve(canonical + suffix).normalize();
    if (!file.startsWith(root)) throw new IllegalArgumentException("导出路径超出工作区");
    return file;
  }

  public OutputStream open(String token) throws IOException {
    return new FilterOutputStream(
        Files.newOutputStream(
            part(token), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
      private long bytes;

      private void reserve(int length) throws IOException {
        if (bytes + length > MAX_BYTES) throw new IOException("导出文件超过16MiB，请缩小筛选范围。");
        bytes += length;
      }

      @Override
      public void write(int value) throws IOException {
        reserve(1);
        out.write(value);
      }

      @Override
      public void write(byte[] data, int offset, int length) throws IOException {
        reserve(length);
        out.write(data, offset, length);
      }
    };
  }

  public void publish(String token) throws IOException {
    try {
      Files.move(part(token), complete(token), StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException unsupported) {
      Files.move(part(token), complete(token));
    }
  }

  // 下载读取前比对发布时保存的长度和摘要，避免交付损坏文件。
  public byte[] verified(String token, long expectedBytes, String expectedHash) throws IOException {
    return verifiedPath(complete(token), expectedBytes, expectedHash);
  }

  public boolean existsComplete(String token) {
    return Files.isRegularFile(complete(token));
  }

  public boolean existsPart(String token) {
    return Files.isRegularFile(part(token));
  }

  public void verifyPart(String token, long bytes, String hash) throws IOException {
    verifiedPath(part(token), bytes, hash);
  }

  private byte[] verifiedPath(Path file, long expectedBytes, String expectedHash)
      throws IOException {
    if (expectedBytes < 0 || expectedBytes > MAX_BYTES) throw new ArtifactInvalid("导出文件大小与凭据不符。");
    byte[] content;
    try (InputStream input = Files.newInputStream(file)) {
      content = input.readNBytes(MAX_BYTES + 1);
    } catch (NoSuchFileException missing) {
      throw new ArtifactInvalid("导出文件已缺失，请重新创建任务。");
    }
    if (content.length != expectedBytes || !sha256(content).equals(expectedHash))
      throw new ArtifactInvalid("导出文件内容与生成凭据不符，请重新创建任务。");
    return content;
  }

  public void discard(String token) throws IOException {
    Files.deleteIfExists(part(token));
    Files.deleteIfExists(complete(token));
  }

  public static MessageDigest digest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("当前JDK缺少SHA-256", unavailable);
    }
  }

  public static String sha256(byte[] bytes) {
    return HexFormat.of().formatHex(digest().digest(bytes));
  }
}
