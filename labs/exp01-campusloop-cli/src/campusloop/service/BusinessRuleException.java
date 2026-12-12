package campusloop.service;

/** 业务规则不允许：状态机不接受该动作、重复操作、一物一单等约束被违反。 */
public final class BusinessRuleException extends ServiceException {

    private static final long serialVersionUID = 1L;

    public BusinessRuleException(String message) {
        super(message);
    }
}
