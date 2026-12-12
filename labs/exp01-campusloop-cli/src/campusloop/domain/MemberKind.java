package campusloop.domain;

/**
 * 校园用户的身份资料。
 *
 * <p>学生或教师只是资料属性，不改变交易权限：两者都同时具备买家与卖家能力。
 */
public enum MemberKind {

    STUDENT("学生"),
    TEACHER("教师");

    private final String label;

    MemberKind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
