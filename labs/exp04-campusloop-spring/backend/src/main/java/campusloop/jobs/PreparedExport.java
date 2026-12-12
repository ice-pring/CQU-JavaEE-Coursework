package campusloop.jobs;

// 文件关闭后形成的生成凭据，先保存再进行文件发布。
public record PreparedExport(int rows, long bytes, String sha256) {}
