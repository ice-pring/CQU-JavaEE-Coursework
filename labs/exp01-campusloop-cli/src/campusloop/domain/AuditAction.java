package campusloop.domain;

/**
 * 需要写入业务时间线的动作类型（见 PLAN 6.2）。
 *
 * <p>只记录会改变业务结果的成功动作；普通界面查询不写日志。
 * 每一次成功变更必须对应一条事件，失败请求不得留下事件。
 */
public enum AuditAction {

    REGISTER("注册账号"),
    PUBLISH_LISTING("发布商品"),
    EDIT_LISTING("编辑商品内容"),
    APPROVE_LISTING("审核通过"),
    REJECT_LISTING("审核拒绝"),
    WITHDRAW_LISTING("下架/撤回商品"),
    RESUBMIT_LISTING("重新提交审核"),
    CREATE_ORDER("创建订单"),
    ACCEPT_ORDER("卖家接单"),
    REJECT_ORDER("卖家拒绝接单"),
    MARK_HANDOVER("标记交付"),
    CONFIRM_RECEIPT("买家确认完成"),
    CANCEL_ORDER("取消订单"),
    EXPIRED_ORDER("预约超时释放"),
    FREEZE_ACCOUNT("冻结账号"),
    UNFREEZE_ACCOUNT("解冻账号"),
    CREATE_REVIEW("提交评价"),
    HIDE_REVIEW("隐藏评价");

    private final String label;

    AuditAction(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
