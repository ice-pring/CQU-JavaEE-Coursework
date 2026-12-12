package campusloop.service;

/** 导出失败：目录不可写、磁盘错误等环境问题（不是业务规则错误）。 */
public final class ExportException extends ServiceException {

    private static final long serialVersionUID = 1L;

    public ExportException(String message) {
        super(message);
    }
}
