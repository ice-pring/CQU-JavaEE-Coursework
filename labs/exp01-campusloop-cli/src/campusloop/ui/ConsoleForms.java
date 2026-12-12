package campusloop.ui;

import campusloop.domain.MoneyRules;
import campusloop.domain.Texts;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.Function;

/** 表单只负责局部重试和输入默认值，复用领域规则；服务层仍执行完整校验。 */
public final class ConsoleForms {
    private final ConsoleIO io;

    public ConsoleForms(ConsoleIO io) { this.io = io; }

    public String requiredText(String prompt, String name, int limit) {
        return read(prompt, value -> Texts.requireNonBlank(value, name, limit), true);
    }

    public String optionalText(String prompt, String name, int limit) {
        return read(prompt, value -> Texts.optionalTrimmed(value, name, limit), false);
    }

    public String editText(String prompt, String name, int limit, String current) {
        return read(prompt, value -> Texts.requireNonBlank(value.isEmpty() ? current : value, name, limit), false);
    }

    public String money(String prompt, boolean optional) {
        return read(prompt, value -> optional && value.isEmpty() ? "" : MoneyRules.format(MoneyRules.requirePrice(value)), !optional);
    }

    public String editMoney(String prompt, String current) {
        return read(prompt, value -> MoneyRules.format(MoneyRules.requirePrice(value.isEmpty() ? current : value)), false);
    }

    public Integer choice(String prompt, int max, Integer defaultValue) {
        String value = read(prompt, raw -> {
            if (raw.isEmpty() && defaultValue != null) { return defaultValue.toString(); }
            try {
                int number = Integer.parseInt(raw);
                if (number >= 0 && number <= max) { return Integer.toString(number); }
            } catch (NumberFormatException ignored) { }
            throw new IllegalArgumentException("请输入 0 到 " + max + " 之间的编号。");
        }, defaultValue == null);
        return value == null ? null : Integer.valueOf(value);
    }

    public Boolean yesNo(String prompt, Boolean defaultValue) {
        String value = read(prompt, raw -> {
            if (raw.isEmpty() && defaultValue != null) { return defaultValue.toString(); }
            return switch (raw.toLowerCase(Locale.ROOT)) {
                case "y", "yes", "是" -> "true";
                case "n", "no", "否" -> "false";
                default -> throw new IllegalArgumentException("请输入 y 或 n。");
            };
        }, defaultValue == null);
        return value == null ? null : Boolean.valueOf(value);
    }

    private String read(String prompt, Function<String, String> validator, boolean blankCancels) {
        while (!io.isInputClosed()) {
            String value = io.readRaw(prompt);
            if (value == null) { return null; }
            if (value.equalsIgnoreCase("/back")) { throw new CancellationException("取消当前表单"); }
            if (value.isEmpty() && blankCancels) { return null; }
            try { return validator.apply(value); }
            catch (IllegalArgumentException error) { io.failure(error.getMessage() + "，请在本项重新输入，或输入 /back 取消。"); }
        }
        return null;
    }
}
