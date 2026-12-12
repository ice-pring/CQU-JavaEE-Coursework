package campusloop.test;

/**
 * 一条具名测试。
 *
 * @param name 测试名称（中文，直接出现在运行输出里）
 * @param body 测试主体，失败时抛出异常
 */
public record TestCase(String name, Runnable body) {
}
