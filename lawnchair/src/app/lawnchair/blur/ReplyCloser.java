/*
 * Copyright 2026, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.blur;

/**
 * Keeps a value a binder call returns open until its reply has been written, then closes it, on
 * the same binder thread that wrote it.
 *
 * A binder service's method returns first and the generated stub writes the result into the
 * reply parcel afterwards, outside any lock the method held. Closing a returned HardwareBuffer
 * from another call (the old "close the previous frame" approach) can therefore land between
 * the two on a second binder thread, and the first caller then gets "This HardwareBuffer has been
 * closed and cannot be written to a parcel". Each binder thread here only ever closes what it
 * returned itself, after its own reply is written.
 *
 * Pure Java with no Android types, so it runs in the Shizuku process and in JVM tests.
 */
public final class ReplyCloser<T extends AutoCloseable> {

    private final ThreadLocal<T> mHeld = new ThreadLocal<>();

    /**
     * Keeps [value] to close once this thread's reply is written, and returns it. Anything this
     * thread still held (a call whose reply was never written) is closed first.
     */
    public T hold(T value) {
        closeHeld();
        if (value != null) mHeld.set(value);
        return value;
    }

    /** Closes what this thread holds, if anything. Safe to call more than once; never throws. */
    public void closeHeld() {
        T value = mHeld.get();
        if (value == null) return;
        mHeld.remove();
        try {
            value.close();
        } catch (Exception ignored) {
            // Already closed or released by the system: nothing left to free.
        }
    }

    /** Whether this thread holds a value waiting for its reply. */
    public boolean isHolding() {
        return mHeld.get() != null;
    }
}
