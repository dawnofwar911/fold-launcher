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

/**
 * Origami Dock's Shizuku user service: runs one shell command as the shell user (split view
 * through WMShell, pop-up windows through am start). Only the dock's own fixed commands are sent.
 */
interface IDockShell {
    /** Runs argv, waits at most timeoutMs, returns "exit=<code>\n<stdout and stderr, at most 16 KB>". */
    String exec(in String[] argv, long timeoutMs) = 1;

    /**
     * As exec, with room for maxBytes of output (at most 192 KB): task lists, which are cut at
     * 16 KB otherwise (build 385). A cut output ends with "[dock shell: output truncated at N bytes]".
     */
    String execMax(in String[] argv, long timeoutMs, int maxBytes) = 2;

    /** Shizuku calls this to stop the service. */
    void destroy() = 16777114;
}
