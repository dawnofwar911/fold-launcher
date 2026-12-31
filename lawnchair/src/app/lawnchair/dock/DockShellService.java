/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.dock;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Runs in Shizuku's process as the shell user (started by name, see proguard.pro), so the dock
 * can use the shell's own commands: WMShell's split command and am start --windowingMode 5. It
 * runs outside the app, so it uses only the JDK and the framework.
 */
public class DockShellService extends IDockShell.Stub {

    private static final int MAX_OUTPUT = 16 * 1024;

    /**
     * Ceiling for {@link #execMax}: a task list on One UI is ~800 bytes per root task (build 385:
     * `am stack list` cut at 16 KB = 20 tasks, so every task below the 20th was "no task"). The
     * answer crosses binder as UTF-16, so 192 KB of output is ~384 KB of parcel.
     */
    private static final int MAX_OUTPUT_CEILING = 192 * 1024;

    /** Appended when the output was cut, so the app can tell a short list from a cut one. */
    public static final String TRUNCATED_MARK = "\n[dock shell: output truncated at ";

    public DockShellService() {
    }

    @Override
    public String exec(String[] argv, long timeoutMs) {
        return run(argv, timeoutMs, MAX_OUTPUT);
    }

    @Override
    public String execMax(String[] argv, long timeoutMs, int maxBytes) {
        return run(argv, timeoutMs, Math.max(1024, Math.min(maxBytes, MAX_OUTPUT_CEILING)));
    }

    private String run(String[] argv, long timeoutMs, final int max) {
        if (argv == null || argv.length == 0) return "exit=-1\nno command";
        Process process = null;
        try {
            process = new ProcessBuilder(argv).redirectErrorStream(true).start();
            final InputStream in = process.getInputStream();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final boolean[] cut = new boolean[1];
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        synchronized (out) {
                            if (out.size() + n > max) cut[0] = true;
                            if (out.size() < max) out.write(buf, 0, Math.min(n, max - out.size()));
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "DockShellOutput");
            reader.start();
            boolean done = process.waitFor(Math.max(100L, timeoutMs), TimeUnit.MILLISECONDS);
            if (!done) {
                process.destroy();
                reader.join(200);
                synchronized (out) {
                    return "exit=-2\n(timed out after " + timeoutMs + " ms) " + new String(out.toByteArray(), StandardCharsets.UTF_8) + mark(cut[0], max);
                }
            }
            reader.join(500);
            synchronized (out) {
                return "exit=" + process.exitValue() + "\n" + new String(out.toByteArray(), StandardCharsets.UTF_8) + mark(cut[0], max);
            }
        } catch (Throwable t) {
            if (process != null) process.destroy();
            return "exit=-1\n" + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    private static String mark(boolean cut, int max) {
        return cut ? TRUNCATED_MARK + max + " bytes]" : "";
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
