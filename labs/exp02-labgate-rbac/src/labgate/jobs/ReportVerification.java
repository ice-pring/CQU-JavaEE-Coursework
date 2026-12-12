package labgate.jobs;

import labgate.io.FileDigest;

public record ReportVerification(JobView task, ExportReceipt receipt, FileDigest actual) {
  public boolean matches() {
    return receipt.bytes() == actual.bytes() && receipt.sha256().equals(actual.sha256());
  }
}
