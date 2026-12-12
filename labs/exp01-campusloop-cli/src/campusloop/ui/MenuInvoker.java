package campusloop.ui;

import campusloop.service.ServiceException;
import java.util.concurrent.CancellationException;

/** 调用者：统一执行命令和呈现错误；业务权限仍由服务校验。 */
public final class MenuInvoker {
    private final ConsoleIO io;

    public MenuInvoker(ConsoleIO io) {
        this.io = io;
    }

    public boolean invoke(MenuCommand command) {
        try {
            return command.execute();
        } catch (CancellationException cancelled) {
            io.info("已取消当前表单，返回主菜单；本次输入尚未提交。");
        } catch (ServiceException error) {
            io.failure(error.getMessage());
        } catch (RuntimeException error) {
            io.failure("操作未能完成：" + error.getMessage());
        }
        return true;
    }
}
