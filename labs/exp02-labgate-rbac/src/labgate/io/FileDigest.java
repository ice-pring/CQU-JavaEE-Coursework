package labgate.io;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import labgate.core.AppException;

/** 直接计算实际文件字节的摘要和长度，保留编码标记与换行差异。 */
public record FileDigest(long bytes, String sha256) {
  public static MessageDigest algorithm() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("JDK lacks SHA-256", e);
    }
  }

  public static FileDigest read(Path path) {
    MessageDigest digest = algorithm();
    long bytes = 0;
    try (InputStream input = Files.newInputStream(path)) {
      byte[] buffer = new byte[32 * 1024];
      int n;
      while ((n = input.read(buffer)) != -1) {
        digest.update(buffer, 0, n);
        bytes += n;
      }
      return new FileDigest(bytes, HexFormat.of().formatHex(digest.digest()));
    } catch (NoSuchFileException e) {
      throw new AppException("RESULT_FILE_MISSING", "报告文件已不存在，请重新生成。", e);
    } catch (AccessDeniedException e) {
      throw new AppException("RESULT_FILE_ACCESS", "无法读取报告文件，请检查本机文件权限。", e);
    } catch (IOException e) {
      throw new AppException("RESULT_FILE_IO", "读取报告失败，请检查文件或运行日志。", e);
    }
  }
}
