package examflow.common;

import java.io.*;
import java.util.Arrays;

/** 只有菜单线程读取键盘。兼容真实终端、IDEA 和重定向输入。 */
public final class ConsoleInput {
    private final Console console = System.console();
    private final BufferedReader fallback = new BufferedReader(new InputStreamReader(System.in));

    public String read(String label) throws IOException {
        return line(label, false).strip();
    }

    public String secret(String label) throws IOException {
        return line(label, true);
    }

    private String line(String label, boolean secret) throws IOException {
        if (console != null && secret) {
            char[] value = console.readPassword("%s > ", label);
            if (value == null) throw new EOFException();
            try {
                return new String(value);
            } finally {
                Arrays.fill(value, ' ');
            }
        }
        System.out.print(label + " > ");
        System.out.flush();
        String value = console == null ? fallback.readLine() : console.readLine();
        if (value == null) throw new EOFException();
        return value;
    }
}
