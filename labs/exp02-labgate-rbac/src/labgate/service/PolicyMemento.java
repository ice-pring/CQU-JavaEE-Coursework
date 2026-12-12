package labgate.service;

/** 备忘录模式：保存指定角色的授权快照，供后续预演恢复使用。 */
public record PolicyMemento(String roleId, String payload) {}
