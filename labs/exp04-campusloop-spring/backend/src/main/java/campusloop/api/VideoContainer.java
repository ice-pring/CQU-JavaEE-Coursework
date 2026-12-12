package campusloop.api;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

final class VideoContainer {
  private record Section(int payload, int end) {
    int length() { return end - payload; }
  }

  private VideoContainer() {}

  static boolean isMp4(byte[] bytes) {
    var data = ByteBuffer.wrap(bytes);
    Section file = new Section(0, bytes.length);
    Section brand = findBox(data, file, "ftyp");
    if (brand == null || brand.length() < 8 ||
        !ascii(bytes, brand.payload(), 4).matches("iso[m2-9]|mp4[12]|avc1|M4V |MSNV|dash")) return false;
    Section metadata = findBox(data, file, "moov");
    Section frames = findBox(data, file, "mdat");
    if (metadata == null || frames == null || frames.length() == 0) return false;
    // MP4也可以只装音频，只有媒体处理器标记为vide的轨道才允许作为聊天视频发送。
    for (int cursor = metadata.payload(); cursor < metadata.end();) {
      Section track = findBox(data, new Section(cursor, metadata.end()), "trak");
      if (track == null) return false;
      Section media = findBox(data, track, "mdia");
      Section handler = media == null ? null : findBox(data, media, "hdlr");
      if (handler != null && handler.length() >= 12 && "vide".equals(ascii(bytes, handler.payload() + 8, 4)))
        return true;
      cursor = track.end();
    }
    return false;
  }

  private static Section findBox(ByteBuffer data, Section parent, String kind) {
    for (int cursor = parent.payload(); cursor <= parent.end() - 8;) {
      long size = Integer.toUnsignedLong(data.getInt(cursor));
      int header = 8;
      if (size == 0) size = parent.end() - cursor;
      else if (size == 1) {
        if (cursor > parent.end() - 16) return null;
        size = data.getLong(cursor + 8);
        header = 16;
      }
      if (size < header || size > parent.end() - cursor) return null;
      int end = cursor + (int) size;
      if (kind.equals(ascii(data.array(), cursor + 4, 4))) return new Section(cursor + header, end);
      cursor = end;
    }
    return null;
  }

  static boolean isWebm(byte[] bytes) {
    Section file = new Section(0, bytes.length);
    Section header = findElement(bytes, file, 0x1a45dfa3);
    Section type = header == null ? null : findElement(bytes, header, 0x4282);
    if (type == null || type.length() != 4 || !"webm".equals(ascii(bytes, type.payload(), 4))) return false;
    Section segment = findElement(bytes, file, 0x18538067);
    if (segment == null) return false;
    Section tracks = findElement(bytes, segment, 0x1654ae6b);
    Section cluster = findElement(bytes, segment, 0x1f43b675);
    if (tracks == null || cluster == null || cluster.length() == 0) return false;
    // WebM也能封装纯音频，轨道类型为1才表示视频。
    for (int cursor = tracks.payload(); cursor < tracks.end();) {
      Section entry = findElement(bytes, new Section(cursor, tracks.end()), 0xae);
      if (entry == null) return false;
      Section trackType = findElement(bytes, entry, 0x83);
      if (trackType != null && trackType.length() == 1 && bytes[trackType.payload()] == 1) return true;
      cursor = entry.end();
    }
    return false;
  }

  private static Section findElement(byte[] bytes, Section parent, int wanted) {
    // EBML的编号保留长度标记，载荷长度需要去掉标记。流式Segment和Cluster可使用未知长度。
    for (int cursor = parent.payload(); cursor < parent.end();) {
      int idWidth = variableWidth(bytes[cursor]);
      if (idWidth > 4 || idWidth >= parent.end() - cursor) return null;
      int id = 0;
      for (int i = 0; i < idWidth; i++) id = (id << 8) | Byte.toUnsignedInt(bytes[cursor++]);
      int width = variableWidth(bytes[cursor]);
      if (width > 8 || width > parent.end() - cursor) return null;
      long size = Byte.toUnsignedInt(bytes[cursor++]) & (0xff >>> width);
      for (int i = 1; i < width; i++) size = (size << 8) | Byte.toUnsignedInt(bytes[cursor++]);
      if (size == (1L << (7 * width)) - 1) {
        if (id != 0x18538067 && id != 0x1f43b675) return null;
        size = parent.end() - cursor;
      }
      if (size > parent.end() - cursor) return null;
      int end = cursor + (int) size;
      if (id == wanted) return new Section(cursor, end);
      cursor = end;
    }
    return null;
  }

  private static int variableWidth(byte value) {
    return Integer.numberOfLeadingZeros(Byte.toUnsignedInt(value)) - 23;
  }

  private static String ascii(byte[] bytes, int offset, int length) {
    return new String(bytes, offset, length, StandardCharsets.ISO_8859_1);
  }
}
