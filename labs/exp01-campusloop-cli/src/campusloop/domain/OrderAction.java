package campusloop.domain;

/** 订单领域动作；与界面菜单、审计动作分开表达。 */
public enum OrderAction {
    ACCEPT, HANDOVER, CONFIRM, CANCEL, EXPIRE
}
