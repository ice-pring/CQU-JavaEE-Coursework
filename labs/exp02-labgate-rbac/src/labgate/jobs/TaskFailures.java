package labgate.jobs;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.*;
import labgate.core.AppException;

/** 用户可修正的文件错误提供具体提示，原异常仍完整保留在日志中。 */
final class TaskFailures {
  private TaskFailures() {}

  static AppException describe(Exception error) {
    if (error instanceof AppException a) return a;
    if (error instanceof InvalidPathException)
      return new AppException("IMPORT_PATH", "文件路径格式无效，请输入本机有效路径。", error);
    if (error instanceof NoSuchFileException)
      return new AppException("FILE_NOT_FOUND", "文件已不存在，请检查路径后重新提交。", error);
    if (error instanceof AccessDeniedException)
      return new AppException("FILE_ACCESS_DENIED", "文件无法访问，请检查读写权限或占用情况。", error);
    if (error instanceof CharacterCodingException)
      return new AppException("FILE_ENCODING", "文件不是有效的 UTF-8，请转换编码后重新提交。", error);
    if (error instanceof IOException)
      return new AppException("FILE_IO", "文件读写失败，请检查存储空间、路径或运行日志。", error);
    return new AppException("TASK_FAILED", "任务处理失败，请凭任务编号查询运行日志。", error);
  }
}
