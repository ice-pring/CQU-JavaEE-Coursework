package campusloop.web;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import jakarta.servlet.http.Part;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 真实图像字节覆盖格式识别、压缩尺寸、解码失败与文件残留。
final class PhotoStorageTest {
  @TempDir Path directory;

  private static byte[] png() throws IOException {
    var output = new ByteArrayOutputStream();
    assertTrue(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", output));
    return output.toByteArray();
  }

  private long files() throws IOException {
    try (var paths = Files.list(directory)) {
      return paths.count();
    }
  }

  @Test
  void optionalEmptyImageKeepsExistingCoverAndRequiredEmptyFails() throws Exception {
    assertNull(PhotoStorage.save(null, directory, false));
    assertEquals(
        422,
        assertThrows(BusinessException.class, () -> PhotoStorage.save(null, directory, true))
            .getStatus());
    assertEquals(0, files());
  }

  @Test
  void decodableContentIsNormalizedWithoutTrustingSubmittedNameOrMime() throws Exception {
    String image =
        PhotoStorage.save(new Upload(png(), "../../cover.html", "text/html"), directory, true);
    assertTrue(image.matches("media/[a-f0-9-]{36}\\.png"));
    assertNotNull(ImageIO.read(directory.resolve(image.substring(6)).toFile()));
    assertEquals(1, files());
  }

  @Test
  void exactFiveMiBIsAcceptedAndOneByteAboveIsRejected() throws Exception {
    byte[] exact = java.util.Arrays.copyOf(png(), 5 * 1024 * 1024);
    PhotoStorage.save(new Upload(exact, "photo.png", "image/png"), directory, true);
    assertEquals(
        413,
        assertThrows(
                BusinessException.class,
                () ->
                    PhotoStorage.save(
                        new Upload(
                            java.util.Arrays.copyOf(exact, exact.length + 1),
                            "photo.png",
                            "image/png"),
                        directory,
                        true))
            .getStatus());
    assertEquals(1, files());
  }

  @Test
  void excessivePixelDimensionsAreRejectedBeforeFullDecode() throws Exception {
    byte[] image = png();
    ByteBuffer.wrap(image, 16, 8).putInt(5000).putInt(5000);
    var crc = new CRC32();
    crc.update(image, 12, 17);
    ByteBuffer.wrap(image, 29, 4).putInt((int) crc.getValue());
    assertEquals(
        422,
        assertThrows(
                BusinessException.class,
                () ->
                    PhotoStorage.save(new Upload(image, "photo.png", "image/png"), directory, true))
            .getStatus());
    assertEquals(0, files());
  }

  @Test
  void forgedImageAndTruncatedDecodeLeaveNoFiles() throws Exception {
    assertEquals(
        422,
        assertThrows(
                BusinessException.class,
                () ->
                    PhotoStorage.save(
                        new Upload(
                            "<svg/>".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            "photo.png",
                            "image/png"),
                        directory,
                        true))
            .getStatus());
    byte[] truncated = java.util.Arrays.copyOf(png(), 40);
    assertThrows(
        IOException.class,
        () -> PhotoStorage.save(new Upload(truncated, "photo.png", "image/png"), directory, true));
    assertEquals(0, files());
  }

  @Test
  void jpegIsReencodedAsPng() throws Exception {
    var output = new ByteArrayOutputStream();
    assertTrue(
        ImageIO.write(new BufferedImage(20, 15, BufferedImage.TYPE_INT_RGB), "jpeg", output));
    String name =
        PhotoStorage.save(
            new Upload(output.toByteArray(), "photo.jpg", "image/jpeg"), directory, true);
    var image = ImageIO.read(directory.resolve(name.substring(6)).toFile());
    assertEquals(20, image.getWidth());
    assertEquals(15, image.getHeight());
  }

  @Test
  void twoDecoderSlotsBoundMemoryAndAreReleasedAfterFailure() throws Exception {
    var entered = new java.util.concurrent.CountDownLatch(2);
    var release = new java.util.concurrent.CountDownLatch(1);
    var invalid = new Upload(new byte[] {1}, "photo.png", "image/png");
    Part blocked =
        (Part)
            java.lang.reflect.Proxy.newProxyInstance(
                Part.class.getClassLoader(),
                new Class<?>[] {Part.class},
                (proxy, method, args) -> {
                  if ("getInputStream".equals(method.getName())) {
                    entered.countDown();
                    if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                      throw new IOException("测试释放超时");
                  }
                  return method.invoke(invalid, args);
                });
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var first =
          pool.submit(
              () ->
                  assertThrows(
                          BusinessException.class,
                          () -> PhotoStorage.save(blocked, directory, true))
                      .getStatus());
      var second =
          pool.submit(
              () ->
                  assertThrows(
                          BusinessException.class,
                          () -> PhotoStorage.save(blocked, directory, true))
                      .getStatus());
      assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(
          503,
          assertThrows(
                  BusinessException.class,
                  () ->
                      PhotoStorage.save(new Upload(png(), "ok.png", "image/png"), directory, true))
              .getStatus());
      assertEquals(0, files());
      release.countDown();
      assertEquals(422, first.get(5, java.util.concurrent.TimeUnit.SECONDS).intValue());
      assertEquals(422, second.get(5, java.util.concurrent.TimeUnit.SECONDS).intValue());
      assertNotNull(PhotoStorage.save(new Upload(png(), "ok.png", "image/png"), directory, true));
      assertEquals(1, files());
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  private record Upload(byte[] bytes, String submittedName, String type) implements Part {
    @Override
    public InputStream getInputStream() {
      return new ByteArrayInputStream(bytes);
    }

    @Override
    public String getContentType() {
      return type;
    }

    @Override
    public String getName() {
      return "photo";
    }

    @Override
    public String getSubmittedFileName() {
      return submittedName;
    }

    @Override
    public long getSize() {
      return bytes.length;
    }

    @Override
    public void write(String name) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void delete() {}

    @Override
    public String getHeader(String name) {
      return null;
    }

    @Override
    public Collection<String> getHeaders(String name) {
      return List.of();
    }

    @Override
    public Collection<String> getHeaderNames() {
      return List.of();
    }
  }
}
