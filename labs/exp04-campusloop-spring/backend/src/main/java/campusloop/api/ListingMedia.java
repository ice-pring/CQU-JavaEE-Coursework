package campusloop.api;

import campusloop.application.BusinessException;
import campusloop.application.ConversationService.Attachment;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class ListingMedia {
  private final Path uploads;
  private final Database database;
  private final Semaphore decoders = new Semaphore(2);

  ListingMedia(CampusLoopSettings settings, Database database) {
    uploads = settings.dataDirectory().resolve("uploads");
    this.database = database;
  }

  Resource find(String path) {
    Resource file;
    if (path.matches("assets/images/[a-zA-Z0-9_-]+\\.(jpg|png)")) file = new ClassPathResource(path);
    else if (path.matches("media/[a-f0-9-]{36}\\.png")) file = new FileSystemResource(uploads.resolve(path.substring(6)));
    else throw unavailable();
    if (!file.isReadable()) throw unavailable();
    return file;
  }

  static BusinessException unavailable() { return new BusinessException(404, "这张图片暂时找不到了。"); }

  String save(MultipartFile photo) throws IOException {
    if (photo.isEmpty()) throw new BusinessException(422, "请重新选择商品照片。");
    if (photo.getSize() > 5 * 1024 * 1024) throw new BusinessException(422, "每张商品照片最多5 MB。");
    if (!decoders.tryAcquire()) throw new BusinessException(503, "当前照片处理较多，请稍后重试。");
    String name = UUID.randomUUID() + ".png";
    var target = uploads.resolve(name);
    boolean saved = false;
    try {
      if (!ImageIO.write(decode(photo, "请选择JPEG或PNG照片。"), "png", target.toFile()))
        throw new IOException("缺少PNG编码器");
      saved = true;
      return "media/" + name;
    } finally {
      decoders.release();
      if (!saved) Files.deleteIfExists(target);
    }
  }

  Attachment chatAttachment(MultipartFile file) {
    if (file.isEmpty() || file.getSize() > 20 * 1024 * 1024)
      throw new BusinessException(422, "请选择非空附件，视频最多20 MB。");
    if (!decoders.tryAcquire()) throw new BusinessException(503, "当前附件处理较多，请稍后重试。");
    try {
      byte[] bytes = file.getBytes();
      if (VideoContainer.isMp4(bytes)) return new Attachment("video/mp4", bytes);
      if (VideoContainer.isWebm(bytes)) return new Attachment("video/webm", bytes);
      if (bytes.length > 5 * 1024 * 1024) throw new BusinessException(422, "图片最多5 MB，支持JPEG和PNG。");
      // 图片解码并转成受控PNG，移除原文件的元数据，限制聊天预览的像素数。
      BufferedImage image = decode(file, "请选择JPEG、PNG图片，或包含画面的MP4、WebM视频。");
      if (Math.max(image.getWidth(), image.getHeight()) > 1200) {
        double scale = 1200.0 / Math.max(image.getWidth(), image.getHeight());
        var thumbnail = new BufferedImage(Math.max(1, (int) (image.getWidth() * scale)),
            Math.max(1, (int) (image.getHeight() * scale)), BufferedImage.TYPE_INT_ARGB);
        var graphics = thumbnail.createGraphics();
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
            java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(image, 0, 0, thumbnail.getWidth(), thumbnail.getHeight(), null);
        graphics.dispose();
        image = thumbnail;
      }
      var output = new ByteArrayOutputStream();
      if (!ImageIO.write(image, "png", output)) throw new IOException("缺少PNG编码器");
      return new Attachment("image/png", output.toByteArray());
    } catch (IOException invalid) {
      throw new BusinessException(422, "附件无法读取，请选择JPEG、PNG、MP4或WebM。");
    } finally {
      decoders.release();
    }
  }

  // 解码前检查声明尺寸，限制并行解码数量以控制上传时的内存开销。
  private static BufferedImage decode(MultipartFile photo, String formatError) throws IOException {
    try (var raw = photo.getInputStream(); var input = ImageIO.createImageInputStream(raw)) {
      // 先检查真实编码和像素大小，避免一次性解码压缩比例过高的图片。
      var readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) throw new BusinessException(422, formatError);
      var reader = readers.next();
      try {
        reader.setInput(input);
        String format = reader.getFormatName();
        if (!("JPEG".equalsIgnoreCase(format) || "PNG".equalsIgnoreCase(format)))
          throw new BusinessException(422, formatError);
        if ((long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000)
          throw new BusinessException(422, "请使用不超过1600万像素的JPEG或PNG照片。");
        return reader.read(0);
      } finally {
        reader.dispose();
      }
    }
  }

  // 清理业务写入失败后留下的文件时，先检查它是否已被其他记录引用。
  void discardUnreferenced(String image) {
    try {
      // 提交结果未确认时以持久化引用为准，保留有效商品和历史快照使用的图片。
      boolean referenced = database.read(connection -> {
        try (var statement = Sql.prepare(connection, """
            SELECT COUNT(*) FROM (
                SELECT image_path FROM listing WHERE image_path=?
                UNION ALL SELECT image_path FROM listing_photo WHERE image_path=?
                UNION ALL SELECT snapshot_image FROM trade_order WHERE snapshot_image=?
                UNION ALL SELECT image_path FROM order_photo WHERE image_path=?
                UNION ALL SELECT context_image FROM inquiry_thread WHERE context_image=?
            )
            """, image, image, image, image, image);
            var rows = statement.executeQuery()) {
          rows.next();
          return rows.getLong(1) > 0;
        }
      });
      if (!referenced) Files.deleteIfExists(uploads.resolve(image.substring(6)));
    } catch (RuntimeException | IOException error) {
      LoggerFactory.getLogger(getClass()).warn("图片引用核验或清理待重试 {}", image, error);
    }
  }
}
