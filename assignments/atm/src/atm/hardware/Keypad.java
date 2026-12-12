package atm.hardware;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** 一行一读，非法输入不会使 Scanner 停留在同一个 token。 */
public final class Keypad {
    public static final class InputEnded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
    private final BufferedReader reader;
    private final boolean useConsole;
    public Keypad(InputStream input) {
        reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        useConsole = input == System.in && System.console() != null;
    }
    public String getInput() {
        try {
            String text = reader.readLine();
            if (text == null) throw new InputEnded();
            return text.trim();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public char[] getPin() {
        if (useConsole) {
            char[] pin = System.console().readPassword();
            if (pin == null) throw new InputEnded();
            return pin;
        }
        return getInput().toCharArray();
    }
}
