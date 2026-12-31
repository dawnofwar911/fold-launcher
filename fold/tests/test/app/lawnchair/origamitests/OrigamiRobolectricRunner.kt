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

package app.lawnchair.origamitests

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.bytecode.InstrumentationConfiguration

/**
 * Robolectric's runner, with Launcher3's aconfig flag classes taken from the app (flags/) instead of
 * Robolectric's android-all jar. android-all carries an older com.android.launcher3.Flags (no
 * modelRepository(), …), and Robolectric's sandbox loads android-all's copy first, so anything that
 * starts LauncherAppState (the Dock page's launcher preview) throws NoSuchMethodError. The flag
 * classes are plain Java with no Android types, so they load fine outside the sandbox.
 */
class OrigamiRobolectricRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method)).apply {
            for (name in FLAG_CLASSES) doNotAcquireClass("com.android.launcher3.$name")
        }.build()

    private companion object {
        val FLAG_CLASSES = listOf(
            "Flags",
            "FeatureFlags",
            "FeatureFlagsImpl",
            "CustomFeatureFlags",
            "FakeFeatureFlagsImpl",
        )
    }
}
