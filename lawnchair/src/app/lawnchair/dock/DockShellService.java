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

    public DockShellService() {
    }

    @Override
    public String exec(String[] argv, long timeoutMs) {
        if (argv == null || argv.length == 0) return "exit=-1\nno command";
        Process process = null;
        try {
            process = new ProcessBuilder(argv).redirectErrorStream(true).start();
            final InputStream in = process.getInputStream();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        synchronized (out) {
                            if (out.size() < MAX_OUTPUT) out.write(buf, 0, Math.min(n, MAX_OUTPUT - out.size()));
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
                    return "exit=-2\n(timed out after " + timeoutMs + " ms) " + new String(out.toByteArray(), StandardCharsets.UTF_8);
                }
            }
            reader.join(500);
            synchronized (out) {
                return "exit=" + process.exitValue() + "\n" + new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Throwable t) {
            if (process != null) process.destroy();
            return "exit=-1\n" + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
