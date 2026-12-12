package campusloop.web;

import campusloop.application.AppContext;
import campusloop.application.BusinessException;
import campusloop.persistence.Sql;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.imageio.ImageIO;

// 将照片规范化为PNG；事务失败后只清理已核实没有业务引用的新文件。
final class PhotoStorage {
  // 像素解码会远大于压缩文件体积，独立限制同时处理的照片数量。
  private static final java.util.concurrent.Semaphore DECODERS =
      new java.util.concurrent.Semaphore(2);

  private PhotoStorage() {}

  static String save(Part part, Path directory, boolean required) throws IOException {
    if (part == null || part.getSize() == 0) {
      if (required) throw new BusinessException(422, "请选择一张商品封面。");
      return null;
    }
    if (part.getSize() > 5 * 1024 * 1024) throw new BusinessException(413, "商品照片请控制在5MiB以内。");
    if (!DECODERS.tryAcquire()) throw new BusinessException(503, "当前照片处理较多，请稍后重新提交，已填写的信息会保留。");
    try {
      return normalize(part, directory);
    } finally {
      DECODERS.release();
    }
  }

  // 先确认真实编码格式与像素规模，再解码为统一PNG，失败时清理尚未完成的新文件。
  private static String normalize(Part part, Path directory) throws IOException {
    String name = UUID.randomUUID() + ".png";
    Path destination = directory.resolve(name);
    boolean saved = false;
    try (var source = part.getInputStream();
        var input = ImageIO.createImageInputStream(source)) {
      var readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) throw new BusinessException(422, "图片内容无法识别，请选择JPEG或PNG照片。");
      var reader = readers.next();
      try {
        reader.setInput(input);
        String format = reader.getFormatName();
        if ((!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format))
            || (long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000)
          throw new BusinessException(422, "请使用不超过1600万像素的JPEG或PNG照片。");
        if (!ImageIO.write(reader.read(0), "png", destination.toFile()))
          throw new IOException("缺少PNG编码器");
        saved = true;
        return "media/" + name;
      } finally {
        reader.dispose();
      }
    } finally {
      if (!saved) Files.deleteIfExists(destination);
    }
  }

  static void discardUnreferenced(
      AppContext app, String image, jakarta.servlet.ServletContext context) {
    if (image == null) return;
    try {
      // 提交返回异常时仍可能已经提交；先核对持久化事实，保留无法确认的文件供后续清理。
      boolean referenced =
          app.database()
              .read(
                  connection -> {
                    try (var statement =
                            Sql.prepare(
                                connection,
                                "SELECT (SELECT COUNT(*) FROM listing WHERE image_path=?)+(SELECT"
                                    + " COUNT(*) FROM trade_order WHERE snapshot_image=?)+(SELECT"
                                    + " COUNT(*) FROM listing_photo WHERE image_path=?)+(SELECT"
                                    + " COUNT(*) FROM order_photo WHERE image_path=?)+(SELECT"
                                    + " COUNT(*) FROM inquiry_thread WHERE context_image=?)",
                                image,
                                image,
                                image,
                                image,
                                image);
                        var rows = statement.executeQuery()) {
                      rows.next();
                      return rows.getLong(1) > 0;
                    }
                  });
      if (!referenced)
        Files.deleteIfExists(app.uploads().resolve(image.substring("media/".length())));
    } catch (IOException | RuntimeException error) {
      context.log("照片引用核验或清理待重试：" + image, error);
    }
  }
}
