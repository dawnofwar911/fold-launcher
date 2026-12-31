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

import android.content.pm.LauncherApps
import android.content.pm.PackageInstaller
import java.util.concurrent.Executor
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLauncherApps

/**
 * Robolectric's LauncherApps, minus the "not currently supported" install-session callbacks:
 * LauncherModel registers one when it starts (InstallSessionTracker), which the Dock page's
 * launcher preview does. With no installs in a test there's nothing to report, so they do nothing.
 */
@Implements(LauncherApps::class)
class OrigamiShadowLauncherApps : ShadowLauncherApps() {
    @Implementation
    override fun registerPackageInstallerSessionCallback(
        executor: Executor,
        callback: PackageInstaller.SessionCallback,
    ) = Unit

    @Implementation
    override fun unregisterPackageInstallerSessionCallback(callback: PackageInstaller.SessionCallback) = Unit
}
